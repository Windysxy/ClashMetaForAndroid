package com.github.kr328.clash.service

import android.content.Context
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.*
import com.github.kr328.clash.service.clash.module.TrafficStatsModule
import com.github.kr328.clash.service.data.Selection
import com.github.kr328.clash.service.data.SelectionDao
import com.github.kr328.clash.service.data.TrafficStatsDao
import com.github.kr328.clash.service.model.AppDomainProxyTrafficRecord
import com.github.kr328.clash.service.model.AppProxyTrafficRecord
import com.github.kr328.clash.service.model.TrafficSessionRecord
import com.github.kr328.clash.service.model.TrafficStatsCodec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.github.kr328.clash.service.remote.IClashManager
import com.github.kr328.clash.service.remote.ILogObserver
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.sendOverrideChanged
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.ReceiveChannel

class ClashManager(private val context: Context) : IClashManager,
    CoroutineScope by CoroutineScope(Dispatchers.IO) {
    private val store = ServiceStore(context)
    private var logReceiver: ReceiveChannel<LogMessage>? = null

    override fun queryTunnelState(): TunnelState {
        return Clash.queryTunnelState()
    }

    override fun queryTrafficTotal(): Long {
        return Clash.queryTrafficTotal()
    }

    override fun queryProxyTrafficTotal(): Long {
        return Clash.queryProxyTrafficTotal()
    }

    override fun queryTrafficSessionsJson(limit: Int): String {
        TrafficStatsModule.flushActiveNow()
        val sessions = TrafficStatsDao().querySessions(limit.coerceIn(1, 500)).map {
            TrafficSessionRecord(
                id = it.id,
                startedAt = it.startedAt,
                endedAt = it.endedAt,
                active = it.active,
                profileName = it.profileName,
                proxyUpload = it.proxyUpload,
                proxyDownload = it.proxyDownload,
                directUpload = it.directUpload,
                directDownload = it.directDownload,
            )
        }
        return TrafficStatsCodec.encodeSessions(sessions)
    }

    override fun queryAppProxyTrafficJson(datePrefix: String): String {
        TrafficStatsModule.flushActiveNow()
        val items = TrafficStatsDao().queryAppTrafficByPrefix(datePrefix).map {
            AppProxyTrafficRecord(
                appKey = it.appKey,
                appLabel = it.appLabel,
                upload = it.upload,
                download = it.download,
            )
        }
        return TrafficStatsCodec.encodeAppTraffic(items)
    }

    override fun querySessionAppTrafficJson(sessionId: Long): String {
        TrafficStatsModule.flushActiveNow()
        val items = TrafficStatsDao().querySessionAppTraffic(sessionId).map {
            AppProxyTrafficRecord(
                appKey = it.appKey,
                appLabel = it.appLabel,
                upload = it.upload,
                download = it.download,
            )
        }
        return TrafficStatsCodec.encodeAppTraffic(items)
    }

    override fun queryAppDomainProxyTrafficJson(datePrefix: String, appKey: String): String {
        TrafficStatsModule.flushActiveNow()
        val items = TrafficStatsDao().queryAppDomainTrafficByPrefix(datePrefix, appKey).map {
            AppDomainProxyTrafficRecord(
                host = it.host,
                rule = it.rule,
                node = it.node,
                upload = it.upload,
                download = it.download,
            )
        }
        return TrafficStatsCodec.encodeDomainTraffic(items)
    }

    override fun querySessionAppDomainTrafficJson(sessionId: Long, appKey: String): String {
        TrafficStatsModule.flushActiveNow()
        val items = TrafficStatsDao().querySessionAppDomainTraffic(sessionId, appKey).map {
            AppDomainProxyTrafficRecord(
                host = it.host,
                rule = it.rule,
                node = it.node,
                upload = it.upload,
                download = it.download,
            )
        }
        return TrafficStatsCodec.encodeDomainTraffic(items)
    }

    override fun queryTodayProxyTrafficTotal(): Long {
        TrafficStatsModule.flushActiveNow()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return TrafficStatsDao().queryProxyTotalForDate(today)
    }

    override fun clearTrafficStats() {
        val dao = TrafficStatsDao()
        dao.clearInactiveSessionAppDomainTraffic()
        dao.clearAppDomainDailyTraffic()
        dao.clearInactiveSessionAppTraffic()
        dao.clearInactiveSessions()
        dao.clearAppDailyTraffic()
    }

    override fun queryProxyGroupNames(excludeNotSelectable: Boolean): List<String> {
        return Clash.queryGroupNames(excludeNotSelectable)
    }

    override fun queryProxyGroup(name: String, proxySort: ProxySort): ProxyGroup {
        return Clash.queryGroup(name, proxySort)
    }

    override fun queryConfiguration(): UiConfiguration {
        return Clash.queryConfiguration()
    }

    override fun queryProviders(): ProviderList {
        return ProviderList(Clash.queryProviders())
    }

    override fun queryOverride(slot: Clash.OverrideSlot): ConfigurationOverride {
        return Clash.queryOverride(slot)
    }

    override fun patchSelector(group: String, name: String): Boolean {
        return Clash.patchSelector(group, name).also {
            val current = store.activeProfile ?: return@also

            if (it) {
                SelectionDao().setSelected(Selection(current, group, name))
            } else {
                SelectionDao().removeSelected(current, group)
            }
        }
    }

    override fun patchOverride(slot: Clash.OverrideSlot, configuration: ConfigurationOverride) {
        Clash.patchOverride(slot, configuration)

        context.sendOverrideChanged()
    }

    override fun clearOverride(slot: Clash.OverrideSlot) {
        Clash.clearOverride(slot)
    }

    override suspend fun healthCheck(group: String) {
        return Clash.healthCheck(group).await()
    }

    override suspend fun updateProvider(type: Provider.Type, name: String) {
        return Clash.updateProvider(type, name).await()
    }

    override fun setLogObserver(observer: ILogObserver?) {
        synchronized(this) {
            logReceiver?.apply {
                cancel()

                Clash.forceGc()
            }

            if (observer != null) {
                logReceiver = Clash.subscribeLogcat().also { c ->
                    launch {
                        try {
                            while (isActive) {
                                observer.newItem(c.receive())
                            }
                        } catch (e: CancellationException) {
                            // intended behavior
                            // ignore
                        } catch (e: Exception) {
                            Log.w("UI crashed", e)
                        } finally {
                            withContext(NonCancellable) {
                                c.cancel()

                                Clash.forceGc()
                            }
                        }
                    }
                }
            }
        }
    }
}