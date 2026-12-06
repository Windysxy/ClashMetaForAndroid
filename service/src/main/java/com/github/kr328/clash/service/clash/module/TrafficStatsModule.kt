package com.github.kr328.clash.service.clash.module

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.data.TrafficSession
import com.github.kr328.clash.service.data.TrafficStatsDao
import com.github.kr328.clash.service.model.TrafficAppKeys
import com.github.kr328.clash.service.node.NodeConfigManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class TrafficStatsModule(service: Service) : Module<Unit>(service) {
    private data class DomainAccum(
        var rule: String,
        var node: String,
        var upload: Long,
        var download: Long,
    )

    private val flushLock = Any()
    private val uidCache = ConcurrentHashMap<Int, Pair<String, String>>()

    @Volatile
    private var sessionId: Long = -1L

    @Volatile
    private var finished: Boolean = false

    @Volatile
    private var currentProfileLabel: String = resolveSessionLabel()

    private fun resolveSessionLabel(): String {
        val profile = StatusProvider.currentProfile?.takeIf { it.isNotBlank() } ?: "Default"
        val node = runCatching {
            val nodes = NodeConfigManager.loadNodes(service)
            val selectedId = NodeConfigManager.loadSelectedNodeId(service)
            NodeConfigManager.resolveEffectiveSelectedNode(nodes, selectedId)?.name
        }.getOrNull()?.takeIf { it.isNotBlank() }

        return if (node != null && !profile.contains(node)) {
            "$profile · $node"
        } else {
            profile
        }
    }

    private fun todayDateKey(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date())
    }

    private fun domainRetentionCutoffDateKey(): String {
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -DOMAIN_RETENTION_DAYS)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun classifyUid(uid: Int): Pair<String, String> {
        if (uid < 0) {
            return TrafficAppKeys.UNKNOWN to LABEL_UNKNOWN
        }
        if (uid < Process.FIRST_APPLICATION_UID) {
            return TrafficAppKeys.SYSTEM to LABEL_SYSTEM
        }

        return uidCache.getOrPut(uid) {
            resolveAppForUid(uid)
        }
    }

    private fun resolveAppForUid(uid: Int): Pair<String, String> {
        val pm = service.packageManager
        val packages = runCatching { pm.getPackagesForUid(uid) }.getOrNull()
        if (packages.isNullOrEmpty()) {
            return TrafficAppKeys.UNKNOWN to LABEL_UNKNOWN
        }

        val sortedPackages = packages.sorted()
        if (sortedPackages.size > 1) {
            val sharedId = runCatching {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(sortedPackages.first(), 0).sharedUserId
            }.getOrNull()
            if (sharedId != null && sharedId.startsWith("android.uid.")) {
                return TrafficAppKeys.SYSTEM to LABEL_SYSTEM
            }
        }

        val pkgName = sortedPackages.first()
        val label = runCatching {
            val appInfo = pm.getApplicationInfo(pkgName, PackageManager.GET_META_DATA)
            pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: pkgName
        }.getOrDefault(pkgName)

        return pkgName to label
    }

    private fun ensureSessionStarted() {
        synchronized(flushLock) {
            if (sessionId > 0L || finished) return
            val dao = TrafficStatsDao()
            runCatching { dao.pruneAppDomainDailyTrafficBefore(domainRetentionCutoffDateKey()) }
            dao.markAllSessionsInactive()
            val now = System.currentTimeMillis()
            currentProfileLabel = resolveSessionLabel()
            sessionId = dao.insertSession(
                TrafficSession(
                    startedAt = now,
                    endedAt = now,
                    active = true,
                    profileName = currentProfileLabel,
                    proxyUpload = 0L,
                    proxyDownload = 0L,
                    directUpload = 0L,
                    directDownload = 0L,
                )
            )
            activeInstance = this
        }
    }

    fun flushNow(markInactive: Boolean = false) {
        synchronized(flushLock) {
            if (finished && !markInactive) return
            if (sessionId <= 0L) {
                if (markInactive) {
                    finished = true
                    if (activeInstance === this) activeInstance = null
                    return
                }
                ensureSessionStarted()
            }

            runCatching {
                val dao = TrafficStatsDao()
                val split = Clash.querySplitTraffic()
                val uidDeltas = Clash.drainUidProxyTraffic()
                val now = System.currentTimeMillis()

                if (uidDeltas.isNotEmpty()) {
                    val dateKey = todayDateKey()
                    val grouped = HashMap<String, Triple<String, Long, Long>>()
                    val groupedDomains = HashMap<Pair<String, String>, DomainAccum>()
                    for (entry in uidDeltas) {
                        if (entry.upload <= 0L && entry.download <= 0L) continue
                        val (appKey, appLabel) = classifyUid(entry.uid)
                        val prev = grouped[appKey]
                        if (prev == null) {
                            grouped[appKey] = Triple(appLabel, entry.upload, entry.download)
                        } else {
                            grouped[appKey] = Triple(
                                prev.first,
                                prev.second + entry.upload,
                                prev.third + entry.download
                            )
                        }
                        val host = entry.host.trim()
                        if (host.isNotEmpty()) {
                            val dKey = appKey to host
                            val dPrev = groupedDomains[dKey]
                            if (dPrev == null) {
                                groupedDomains[dKey] = DomainAccum(
                                    rule = entry.rule,
                                    node = entry.node,
                                    upload = entry.upload,
                                    download = entry.download,
                                )
                            } else {
                                if (entry.rule.isNotBlank()) dPrev.rule = entry.rule
                                if (entry.node.isNotBlank()) dPrev.node = entry.node
                                dPrev.upload += entry.upload
                                dPrev.download += entry.download
                            }
                        }
                    }
                    for ((appKey, triple) in grouped) {
                        dao.accumulateAppTraffic(
                            dateKey = dateKey,
                            appKey = appKey,
                            appLabel = triple.first,
                            uploadDelta = triple.second,
                            downloadDelta = triple.third,
                        )
                        dao.accumulateSessionAppTraffic(
                            sessionId = sessionId,
                            appKey = appKey,
                            appLabel = triple.first,
                            uploadDelta = triple.second,
                            downloadDelta = triple.third,
                        )
                    }
                    for ((dKey, accum) in groupedDomains) {
                        dao.accumulateAppDomainTraffic(
                            dateKey = dateKey,
                            appKey = dKey.first,
                            host = dKey.second,
                            rule = accum.rule,
                            node = accum.node,
                            uploadDelta = accum.upload,
                            downloadDelta = accum.download,
                        )
                        dao.accumulateSessionAppDomainTraffic(
                            sessionId = sessionId,
                            appKey = dKey.first,
                            host = dKey.second,
                            rule = accum.rule,
                            node = accum.node,
                            uploadDelta = accum.upload,
                            downloadDelta = accum.download,
                        )
                    }
                }

                dao.updateSession(
                    id = sessionId,
                    endedAt = now,
                    active = !markInactive,
                    profileName = currentProfileLabel,
                    proxyUpload = split.proxyUpTotal,
                    proxyDownload = split.proxyDownTotal,
                    directUpload = split.directUpTotal,
                    directDownload = split.directDownTotal,
                )

                if (markInactive) {
                    finished = true
                    if (activeInstance === this) activeInstance = null
                }
            }.onFailure { e ->
                Log.w("TrafficStatsModule flush failed: ${e.message}", e)
            }
        }
    }

    suspend fun finish() {
        withContext(NonCancellable + Dispatchers.IO) {
            flushNow(markInactive = true)
        }
    }

    override suspend fun run() = coroutineScope {
        withContext(Dispatchers.IO) {
            ensureSessionStarted()
        }

        val profileLoaded = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_PROFILE_LOADED)
        }

        val packageChanged = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }

        val ticker = ticker(TimeUnit.SECONDS.toMillis(3))

        try {
            while (true) {
                select<Unit> {
                    profileLoaded.onReceive {
                        currentProfileLabel = resolveSessionLabel()
                        withContext(Dispatchers.IO) {
                            flushNow(markInactive = false)
                        }
                    }
                    packageChanged.onReceive {
                        uidCache.clear()
                    }
                    ticker.onReceive {
                        withContext(Dispatchers.IO) {
                            flushNow(markInactive = false)
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                flushNow(markInactive = true)
            }
        }
    }

    companion object {
        private const val LABEL_SYSTEM = "系统服务"
        private const val LABEL_UNKNOWN = "未知来源"
        private const val DOMAIN_RETENTION_DAYS = 90

        @Volatile
        private var activeInstance: TrafficStatsModule? = null

        fun flushActiveNow() {
            activeInstance?.flushNow(markInactive = false)
        }

        fun activeSessionId(): Long {
            return activeInstance?.sessionId ?: -1L
        }
    }
}
