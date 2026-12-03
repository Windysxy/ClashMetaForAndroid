package com.github.kr328.clash.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.github.kr328.clash.ProfilesActivity
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.util.sendBroadcastSelf
import com.github.kr328.clash.service.widget.WidgetRenderer
import com.github.kr328.clash.util.startClashService
import com.github.kr328.clash.util.stopClashService
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.util.withProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

abstract class BaseClashWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        scope.launch {
            try {
                refreshState(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        when (intent.action) {
            Intents.ACTION_WIDGET_TOGGLE -> {
                val pending = goAsync()
                scope.launch {
                    try {
                        handleToggle(context.applicationContext)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_MIUI_APPWIDGET_UPDATE,
            Intents.ACTION_CLASH_STARTED,
            Intents.ACTION_CLASH_STOPPED,
            Intents.ACTION_PROFILE_LOADED,
            Intents.ACTION_PROFILE_CHANGED,
            Intents.ACTION_SERVICE_RECREATED -> {
                val pending = goAsync()
                scope.launch {
                    try {
                        refreshState(context.applicationContext)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private suspend fun refreshState(context: Context) {
        if (!WidgetRenderer.hasAnyWidget(context)) return

        val running = runCatching { StatusClient(context).currentProfile() != null }.getOrDefault(false)
        if (running) {
            context.sendBroadcastSelf(Intent(Intents.ACTION_WIDGET_REFRESH))
            return
        }

        val todayProxy = runCatching {
            withClash { queryTodayProxyTrafficTotal() }
        }.getOrDefault(0L)

        WidgetRenderer.updateAllWidgets(
            context,
            WidgetRenderer.Snapshot(
                mode = WidgetRenderer.Mode.Stopped,
                nodeLabel = WidgetRenderer.resolveNodeLabel(context),
                todayProxyTotal = todayProxy,
            ),
        )
    }

    private suspend fun handleToggle(context: Context) {
        val running = runCatching { StatusClient(context).currentProfile() != null }.getOrDefault(false)
        val nodeLabel = WidgetRenderer.resolveNodeLabel(context)

        if (running) {
            WidgetRenderer.updateAllWidgets(
                context,
                WidgetRenderer.Snapshot(
                    mode = WidgetRenderer.Mode.Stopping,
                    nodeLabel = nodeLabel,
                ),
            )
            context.stopClashService()
            return
        }

        val active = runCatching { withProfile { queryActive() } }.getOrNull()
        if (active == null || !active.imported) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, DesignR.string.no_profile_selected, Toast.LENGTH_LONG).show()
                context.startActivity(
                    ProfilesActivity::class.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            refreshState(context)
            return
        }

        WidgetRenderer.updateAllWidgets(
            context,
            WidgetRenderer.Snapshot(
                mode = WidgetRenderer.Mode.Starting,
                nodeLabel = nodeLabel,
            ),
        )

        val vpnRequest = context.startClashService()
        if (vpnRequest != null) {
            val authIntent = Intent()
                .setComponent(Components.WIDGET_TOGGLE_ACTIVITY)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            context.startActivity(authIntent)
        }
    }

    companion object {
        private const val ACTION_MIUI_APPWIDGET_UPDATE = "miui.appwidget.action.APPWIDGET_UPDATE"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
