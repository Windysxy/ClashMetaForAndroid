package com.github.kr328.clash

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.TrafficStatsDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.model.AppProxyTrafficRecord
import com.github.kr328.clash.service.model.TrafficSessionRecord
import com.github.kr328.clash.service.model.TrafficStatsCodec
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.sendFloatingWindowChanged
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

class TrafficStatsActivity : BaseActivity<TrafficStatsDesign>() {
    private val openCurrentSessionSignals = Channel<Unit>(Channel.CONFLATED)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isTaskRoot) {
                    startActivity(
                        MainActivity::class.intent.addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    )
                }
                finish()
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(Intents.EXTRA_OPEN_CURRENT_SESSION, false)) {
            intent.removeExtra(Intents.EXTRA_OPEN_CURRENT_SESSION)
            openCurrentSessionSignals.trySend(Unit)
        }
    }

    override suspend fun main() {
        val srvStore = ServiceStore(this)
        val design = TrafficStatsDesign(this)
        setContentDesign(design)

        var currentTab = TrafficStatsDesign.Tab.Apps
        var currentPeriod = TrafficStatsDesign.Period.Day
        var anchor = Calendar.getInstance()
        var activeDetailHandle: TrafficStatsDesign.SessionDetailHandle? = null
        var activeDomainHandle: TrafficStatsDesign.DomainDetailHandle? = null

        suspend fun syncFloatingToggleUi() {
            val enabled = srvStore.floatingTrafficWindow && hasOverlayPermission()
            if (srvStore.floatingTrafficWindow && !enabled) {
                srvStore.floatingTrafficWindow = false
            }
            design.setFloatingWindowEnabled(enabled)
        }

        suspend fun refreshAll(): List<TrafficSessionRecord> {
            syncFloatingToggleUi()

            val (label, prefix, canGoNext) = buildPeriodQuery(currentPeriod, anchor)
            val appsJson = withClash { queryAppProxyTrafficJson(prefix) }
            val appItems = TrafficStatsCodec.decodeAppTraffic(appsJson)
            design.patchAppTraffic(label, canGoNext, appItems)

            val sessionsJson = withClash { queryTrafficSessionsJson(200) }
            val sessionItems = TrafficStatsCodec.decodeSessions(sessionsJson)
            design.patchSessions(sessionItems)

            val handle = activeDetailHandle
            if (handle != null && handle.isShowing) {
                val updatedSession = sessionItems.firstOrNull { it.id == handle.sessionId }
                if (updatedSession != null) {
                    val detailJson = withClash { querySessionAppTrafficJson(updatedSession.id) }
                    val detailItems = TrafficStatsCodec.decodeAppTraffic(detailJson)
                    withContext(Dispatchers.Main) {
                        handle.update(updatedSession, detailItems)
                    }
                }
            }

            val domainHandle = activeDomainHandle
            if (domainHandle != null && domainHandle.isShowing) {
                val sid = domainHandle.sessionId
                val (scopeLabel, domainsJson) = if (sid != null) {
                    val matchedSession = sessionItems.firstOrNull { it.id == sid }
                    val sLabel = if (matchedSession == null || matchedSession.active) {
                        getString(DesignR.string.traffic_domain_session_scope)
                    } else {
                        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(matchedSession.startedAt))
                    }
                    sLabel to withClash { querySessionAppDomainTrafficJson(sid, domainHandle.appKey) }
                } else {
                    label to withClash { queryAppDomainProxyTrafficJson(prefix, domainHandle.appKey) }
                }
                val domainItems = TrafficStatsCodec.decodeDomainTraffic(domainsJson)
                withContext(Dispatchers.Main) {
                    domainHandle.update(scopeLabel, domainItems)
                }
            }

            return sessionItems
        }

        suspend fun openAppDomainDetail(app: AppProxyTrafficRecord) {
            activeDomainHandle?.dismiss()
            val (label, prefix, _) = buildPeriodQuery(currentPeriod, anchor)
            val domainsJson = withClash { queryAppDomainProxyTrafficJson(prefix, app.appKey) }
            val domainItems = TrafficStatsCodec.decodeDomainTraffic(domainsJson)
            activeDomainHandle = design.showAppDomainDetail(
                app = app,
                scopeLabel = label,
                sessionId = null,
                domainItems = domainItems,
            )
        }

        suspend fun openSessionAppDomainDetail(
            session: TrafficSessionRecord,
            app: AppProxyTrafficRecord,
        ) {
            activeDomainHandle?.dismiss()
            val domainsJson = withClash { querySessionAppDomainTrafficJson(session.id, app.appKey) }
            val domainItems = TrafficStatsCodec.decodeDomainTraffic(domainsJson)
            val sLabel = if (session.active) {
                getString(DesignR.string.traffic_domain_session_scope)
            } else {
                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(session.startedAt))
            }
            activeDomainHandle = design.showAppDomainDetail(
                app = app,
                scopeLabel = sLabel,
                sessionId = session.id,
                domainItems = domainItems,
            )
        }

        suspend fun openSessionDetail(session: TrafficSessionRecord) {
            activeDetailHandle?.dismiss()
            val detailAppsJson = withClash { querySessionAppTrafficJson(session.id) }
            val detailApps = TrafficStatsCodec.decodeAppTraffic(detailAppsJson)
            val refreshedSessionsJson = withClash { queryTrafficSessionsJson(200) }
            val refreshedSessions = TrafficStatsCodec.decodeSessions(refreshedSessionsJson)
            val latestSession = refreshedSessions.firstOrNull { it.id == session.id } ?: session
            activeDetailHandle = design.showSessionDetail(latestSession, detailApps)
        }

        suspend fun openCurrentSessionFromOverlay() {
            currentTab = TrafficStatsDesign.Tab.Sessions
            design.selectTab(TrafficStatsDesign.Tab.Sessions)
            val sessions = refreshAll()
            val target = sessions.firstOrNull { it.active } ?: sessions.firstOrNull()
            if (target != null) {
                openSessionDetail(target)
            }
        }

        val initialOpenCurrent = intent?.getBooleanExtra(Intents.EXTRA_OPEN_CURRENT_SESSION, false) == true
        if (initialOpenCurrent) {
            intent?.removeExtra(Intents.EXTRA_OPEN_CURRENT_SESSION)
            openCurrentSessionFromOverlay()
        } else {
            refreshAll()
        }

        val autoRefresh = ticker(TimeUnit.SECONDS.toMillis(3))

        while (isActive) {
            select<Unit> {
                openCurrentSessionSignals.onReceive {
                    openCurrentSessionFromOverlay()
                }
                events.onReceive {
                    when (it) {
                        Event.ActivityStart,
                        Event.ClashStart,
                        Event.ClashStop,
                        Event.ServiceRecreated -> refreshAll()
                        else -> Unit
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        is TrafficStatsDesign.Request.SelectTab -> {
                            currentTab = req.tab
                            refreshAll()
                        }
                        is TrafficStatsDesign.Request.SelectPeriod -> {
                            currentPeriod = req.period
                            anchor = Calendar.getInstance()
                            refreshAll()
                        }
                        is TrafficStatsDesign.Request.ShiftPeriod -> {
                            val candidate = (anchor.clone() as Calendar).apply {
                                when (currentPeriod) {
                                    TrafficStatsDesign.Period.Day -> add(Calendar.DAY_OF_MONTH, req.delta)
                                    TrafficStatsDesign.Period.Month -> add(Calendar.MONTH, req.delta)
                                    TrafficStatsDesign.Period.Year -> add(Calendar.YEAR, req.delta)
                                }
                            }
                            if (!isAfterToday(currentPeriod, candidate)) {
                                anchor = candidate
                                refreshAll()
                            }
                        }
                        is TrafficStatsDesign.Request.OpenSessionDetail -> {
                            openSessionDetail(req.session)
                        }
                        is TrafficStatsDesign.Request.OpenAppDomainDetail -> {
                            openAppDomainDetail(req.app)
                        }
                        is TrafficStatsDesign.Request.OpenSessionAppDomainDetail -> {
                            openSessionAppDomainDetail(req.session, req.app)
                        }
                        TrafficStatsDesign.Request.ToggleFloatingWindow -> {
                            val currentlyEnabled = srvStore.floatingTrafficWindow && hasOverlayPermission()
                            if (currentlyEnabled) {
                                srvStore.floatingTrafficWindow = false
                                sendFloatingWindowChanged()
                                syncFloatingToggleUi()
                                design.showToast(DesignR.string.floating_traffic_disabled, ToastDuration.Short)
                            } else {
                                if (!hasOverlayPermission()) {
                                    design.showToast(
                                        DesignR.string.floating_traffic_permission_required,
                                        ToastDuration.Long,
                                    )
                                    requestOverlayPermission()
                                }
                                if (hasOverlayPermission()) {
                                    srvStore.floatingTrafficWindow = true
                                    sendFloatingWindowChanged()
                                    syncFloatingToggleUi()
                                    design.showToast(DesignR.string.floating_traffic_enabled, ToastDuration.Short)
                                }
                            }
                        }
                        TrafficStatsDesign.Request.Refresh -> {
                            refreshAll()
                        }
                        TrafficStatsDesign.Request.Clear -> {
                            if (design.confirmClear()) {
                                withClash { clearTrafficStats() }
                                design.showToast(DesignR.string.traffic_cleared, ToastDuration.Short)
                                refreshAll()
                            }
                        }
                    }
                }
                if (clashRunning) {
                    autoRefresh.onReceive {
                        refreshAll()
                    }
                }
            }
        }
    }

    private fun hasOverlayPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
    }

    private suspend fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching {
            startActivityForResult(ActivityResultContracts.StartActivityForResult(), intent)
        }
    }

    private fun isAfterToday(period: TrafficStatsDesign.Period, target: Calendar): Boolean {
        val now = Calendar.getInstance()
        return when (period) {
            TrafficStatsDesign.Period.Day -> {
                val y1 = target.get(Calendar.YEAR)
                val y2 = now.get(Calendar.YEAR)
                y1 > y2 || (y1 == y2 && target.get(Calendar.DAY_OF_YEAR) > now.get(Calendar.DAY_OF_YEAR))
            }
            TrafficStatsDesign.Period.Month -> {
                val y1 = target.get(Calendar.YEAR)
                val y2 = now.get(Calendar.YEAR)
                y1 > y2 || (y1 == y2 && target.get(Calendar.MONTH) > now.get(Calendar.MONTH))
            }
            TrafficStatsDesign.Period.Year -> {
                target.get(Calendar.YEAR) > now.get(Calendar.YEAR)
            }
        }
    }

    private fun buildPeriodQuery(
        period: TrafficStatsDesign.Period,
        anchor: Calendar,
    ): Triple<String, String, Boolean> {
        val next = (anchor.clone() as Calendar).apply {
            when (period) {
                TrafficStatsDesign.Period.Day -> add(Calendar.DAY_OF_MONTH, 1)
                TrafficStatsDesign.Period.Month -> add(Calendar.MONTH, 1)
                TrafficStatsDesign.Period.Year -> add(Calendar.YEAR, 1)
            }
        }
        val canGoNext = !isAfterToday(period, next)

        val date = anchor.time
        return when (period) {
            TrafficStatsDesign.Period.Day -> {
                val label = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)
                Triple(label, label, canGoNext)
            }
            TrafficStatsDesign.Period.Month -> {
                val label = SimpleDateFormat("yyyy-MM", Locale.US).format(date)
                Triple(label, "$label-%", canGoNext)
            }
            TrafficStatsDesign.Period.Year -> {
                val label = SimpleDateFormat("yyyy", Locale.US).format(date)
                Triple(label, "$label-%", canGoNext)
            }
        }
    }
}
