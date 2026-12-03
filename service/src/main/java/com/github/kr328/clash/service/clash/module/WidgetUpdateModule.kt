package com.github.kr328.clash.service.clash.module

import android.app.Service
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.data.TrafficStatsDao
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.widget.WidgetRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class WidgetUpdateModule(service: Service) : Module<Unit>(service) {
    private val store = ServiceStore(service)

    @Volatile
    private var stoppedPushed = false

    private var cachedTodayProxy = 0L
    private var cachedTodayDate = ""
    private var lastTodayQueryMs = 0L

    private suspend fun resolveTodayProxyTotal(currentSessionProxy: Long): Long {
        val now = System.currentTimeMillis()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        if (today != cachedTodayDate || now - lastTodayQueryMs >= 15_000L) {
            cachedTodayProxy = runCatching {
                withContext(Dispatchers.IO) {
                    TrafficStatsDao().queryProxyTotalForDate(today)
                }
            }.getOrDefault(cachedTodayProxy)
            cachedTodayDate = today
            lastTodayQueryMs = now
        }
        return maxOf(cachedTodayProxy, currentSessionProxy)
    }

    private suspend fun pushRunning() {
        if (!WidgetRenderer.hasAnyWidget(service)) return
        runCatching {
            val split = Clash.querySplitTraffic()
            WidgetRenderer.updateAllWidgets(
                service,
                WidgetRenderer.Snapshot(
                    mode = WidgetRenderer.Mode.Running,
                    nodeLabel = WidgetRenderer.resolveNodeLabel(service),
                    proxyUpNow = split.proxyUpNow,
                    proxyDownNow = split.proxyDownNow,
                    proxyTotal = split.proxyTotal,
                    directTotal = split.directTotal,
                    todayProxyTotal = resolveTodayProxyTotal(split.proxyTotal),
                )
            )
        }.onFailure { e ->
            Log.w("WidgetUpdateModule pushRunning failed: ${e.message}", e)
        }
    }

    suspend fun pushStoppedState() {
        withContext(NonCancellable + Dispatchers.IO) {
            if (stoppedPushed) return@withContext
            stoppedPushed = true
            if (!WidgetRenderer.hasAnyWidget(service)) return@withContext
            runCatching {
                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val todayProxy = TrafficStatsDao().queryProxyTotalForDate(today)
                WidgetRenderer.updateAllWidgets(
                    service,
                    WidgetRenderer.Snapshot(
                        mode = WidgetRenderer.Mode.Stopped,
                        nodeLabel = WidgetRenderer.resolveNodeLabel(service),
                        todayProxyTotal = todayProxy,
                    )
                )
            }.onFailure { e ->
                Log.w("WidgetUpdateModule pushStopped failed: ${e.message}", e)
            }
        }
    }

    override suspend fun run() = coroutineScope {
        var interactive = service.getSystemService<PowerManager>()?.isInteractive ?: true

        val screenToggle = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }

        val refreshEvents = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_PROFILE_LOADED)
            addAction(Intents.ACTION_WIDGET_SETTINGS_CHANGED)
            addAction(Intents.ACTION_WIDGET_REFRESH)
        }

        var intervalSec = store.widgetRefreshIntervalSec.coerceIn(1, 30)
        var tickChannel = ticker(TimeUnit.SECONDS.toMillis(intervalSec.toLong()))

        try {
            if (interactive) {
                pushRunning()
            }

            while (true) {
                select<Unit> {
                    screenToggle.onReceive {
                        when (it.action) {
                            Intent.ACTION_SCREEN_ON -> {
                                interactive = true
                                pushRunning()
                            }
                            Intent.ACTION_SCREEN_OFF -> {
                                interactive = false
                            }
                        }
                    }
                    refreshEvents.onReceive {
                        val newInterval = store.widgetRefreshIntervalSec.coerceIn(1, 30)
                        if (newInterval != intervalSec) {
                            intervalSec = newInterval
                            tickChannel.cancel()
                            tickChannel = ticker(TimeUnit.SECONDS.toMillis(intervalSec.toLong()))
                        }
                        if (interactive) {
                            pushRunning()
                        }
                    }
                    if (interactive) {
                        tickChannel.onReceive {
                            pushRunning()
                        }
                    }
                }
            }
        } finally {
            tickChannel.cancel()
            pushStoppedState()
        }
    }
}
