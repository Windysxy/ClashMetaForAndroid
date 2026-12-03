package com.github.kr328.clash.service.clash.module

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.compat.getColorCompat
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.compat.startForegroundCompat
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import java.util.concurrent.TimeUnit

class DynamicNotificationModule(service: Service) : Module<Unit>(service) {
    private val store = ServiceStore(service)
    private val notificationManager = NotificationManagerCompat.from(service)

    private var profileTitle: String = StatusProvider.currentProfile ?: "Not Selected"

    private val mainPendingIntent: PendingIntent = PendingIntent.getActivity(
        service,
        R.id.nf_clash_status,
        Intent().setComponent(Components.MAIN_ACTIVITY)
            .setFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
        pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
    )

    private val detailsPendingIntent: PendingIntent = PendingIntent.getActivity(
        service,
        R.id.nf_clash_status + 101,
        Intent().setComponent(Components.TRAFFIC_STATS_ACTIVITY)
            .putExtra(Intents.EXTRA_OPEN_CURRENT_SESSION, true)
            .setFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
        pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
    )

    private fun buildNotification(): Notification {
        val split = Clash.querySplitTraffic()
        val islandEnabled = store.superIslandTraffic

        val upSpeedCompact = "${SuperIslandHelper.formatCompactSpeed(split.proxyUpNow)}/s"
        val downSpeedCompact = "${SuperIslandHelper.formatCompactSpeed(split.proxyDownNow)}/s"
        val upSpeedFull = "${formatTrafficBytes(split.proxyUpNow)}/s"
        val downSpeedFull = "${formatTrafficBytes(split.proxyDownNow)}/s"
        val totalProxy = formatTrafficBytes(split.proxyTotal)
        val uploaded = formatTrafficBytes(split.proxyUpTotal)
        val downloaded = formatTrafficBytes(split.proxyDownTotal)

        val inlineText = service.getString(
            R.string.clash_notification_proxy_inline,
            upSpeedCompact,
            downSpeedCompact,
            totalProxy,
        )
        val subText = service.getString(
            R.string.clash_notification_proxy_session_sub,
            totalProxy,
        )
        val expandedText = service.getString(
            R.string.clash_notification_proxy_expanded,
            upSpeedFull,
            downSpeedFull,
            totalProxy,
            uploaded,
            downloaded,
        )

        if (islandEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nativeBuilder = Notification.Builder(service, StaticNotificationModule.CHANNEL_ID_ISLAND)
                .setSmallIcon(R.drawable.ic_logo_service)
                .setOngoing(true)
                .setColor(service.getColorCompat(R.color.color_clash))
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentTitle(profileTitle)
                .setContentText(inlineText)
                .setSubText(subText)
                .setContentIntent(mainPendingIntent)
                .setStyle(Notification.BigTextStyle().bigText(expandedText))
                .addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(service, R.drawable.ic_logo_service),
                        service.getString(R.string.clash_notification_action_details),
                        detailsPendingIntent,
                    ).build()
                )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                nativeBuilder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }

            SuperIslandHelper.applySuperIsland(
                context = service,
                builder = nativeBuilder,
                displayMode = store.superIslandDisplayMode,
                proxyUpNow = split.proxyUpNow,
                proxyDownNow = split.proxyDownNow,
                proxyUpTotal = split.proxyUpTotal,
                proxyDownTotal = split.proxyDownTotal,
            )

            return nativeBuilder.build()
        }

        return NotificationCompat.Builder(service, StaticNotificationModule.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo_service)
            .setOngoing(true)
            .setColor(service.getColorCompat(R.color.color_clash))
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentTitle(profileTitle)
            .setContentText(inlineText)
            .setSubText(subText)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(mainPendingIntent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .addAction(
                0,
                service.getString(R.string.clash_notification_action_details),
                detailsPendingIntent,
            )
            .build()
    }

    private fun update() {
        notificationManager.notify(R.id.nf_clash_status, buildNotification())
    }

    override suspend fun run() = coroutineScope {
        var shouldUpdate = service.getSystemService<PowerManager>()?.isInteractive ?: true

        val screenToggle = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }

        val profileLoaded = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_PROFILE_LOADED)
        }

        val superIslandChanged = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_SUPER_ISLAND_CHANGED)
        }

        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))

        if (shouldUpdate) {
            update()
        }

        while (true) {
            select<Unit> {
                screenToggle.onReceive {
                    when (it.action) {
                        Intent.ACTION_SCREEN_ON -> {
                            shouldUpdate = true
                            update()
                        }
                        Intent.ACTION_SCREEN_OFF ->
                            shouldUpdate = false
                    }
                }
                profileLoaded.onReceive {
                    profileTitle = StatusProvider.currentProfile ?: "Not selected"
                    update()
                }
                superIslandChanged.onReceive {
                    service.startForegroundCompat(R.id.nf_clash_status, buildNotification())
                }
                if (shouldUpdate) {
                    ticker.onReceive {
                        update()
                    }
                }
            }
        }
    }
}
