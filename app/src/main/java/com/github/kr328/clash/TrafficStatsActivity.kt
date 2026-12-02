package com.github.kr328.clash

import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.TrafficStatsDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.model.TrafficStatsCodec
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

class TrafficStatsActivity : BaseActivity<TrafficStatsDesign>() {
    override suspend fun main() {
        val design = TrafficStatsDesign(this)
        setContentDesign(design)

        var currentTab = TrafficStatsDesign.Tab.Apps
        var currentPeriod = TrafficStatsDesign.Period.Day
        var anchor = Calendar.getInstance()

        suspend fun refreshAll() {
            val (label, prefix, canGoNext) = buildPeriodQuery(currentPeriod, anchor)
            val appsJson = withClash { queryAppProxyTrafficJson(prefix) }
            val appItems = TrafficStatsCodec.decodeAppTraffic(appsJson)
            design.patchAppTraffic(label, canGoNext, appItems)

            val sessionsJson = withClash { queryTrafficSessionsJson(200) }
            val sessionItems = TrafficStatsCodec.decodeSessions(sessionsJson)
            design.patchSessions(sessionItems)
        }

        refreshAll()

        val autoRefresh = ticker(TimeUnit.SECONDS.toMillis(3))

        while (isActive) {
            select<Unit> {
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
                            val detailAppsJson = withClash {
                                querySessionAppTrafficJson(req.session.id)
                            }
                            val detailApps = TrafficStatsCodec.decodeAppTraffic(detailAppsJson)
                            val refreshedSessionsJson = withClash { queryTrafficSessionsJson(200) }
                            val refreshedSessions = TrafficStatsCodec.decodeSessions(refreshedSessionsJson)
                            val latestSession = refreshedSessions.firstOrNull { it.id == req.session.id } ?: req.session
                            design.showSessionDetail(latestSession, detailApps)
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
                        if (currentTab == TrafficStatsDesign.Tab.Apps || currentTab == TrafficStatsDesign.Tab.Sessions) {
                            refreshAll()
                        }
                    }
                }
            }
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
