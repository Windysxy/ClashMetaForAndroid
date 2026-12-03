package com.github.kr328.clash.service.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.clash.module.SuperIslandHelper
import com.github.kr328.clash.service.node.NodeConfigManager

object WidgetRenderer {
    private const val REQ_TOGGLE = 41001
    private const val REQ_OPEN_MAIN = 41002
    private const val REQ_OPEN_SESSION = 41003

    enum class Mode {
        Stopped,
        Starting,
        Running,
        Stopping,
    }

    data class Snapshot(
        val mode: Mode,
        val nodeLabel: String,
        val proxyUpNow: Long = 0L,
        val proxyDownNow: Long = 0L,
        val proxyTotal: Long = 0L,
        val directTotal: Long = 0L,
        val todayProxyTotal: Long = 0L,
    )

    fun hasAnyWidget(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        val cardIds = runCatching { manager.getAppWidgetIds(Components.TRAFFIC_WIDGET_PROVIDER) }.getOrNull()
        if (cardIds != null && cardIds.isNotEmpty()) return true
        val compactIds = runCatching { manager.getAppWidgetIds(Components.COMPACT_WIDGET_PROVIDER) }.getOrNull()
        return compactIds != null && compactIds.isNotEmpty()
    }

    fun resolveNodeLabel(context: Context): String {
        val node = runCatching {
            val nodes = NodeConfigManager.loadNodes(context)
            val selectedId = NodeConfigManager.loadSelectedNodeId(context)
            NodeConfigManager.resolveEffectiveSelectedNode(nodes, selectedId)?.name
        }.getOrNull()?.takeIf { it.isNotBlank() }

        if (node != null) return node

        return StatusProvider.currentProfile?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.widget_no_node)
    }

    fun updateAllWidgets(context: Context, snapshot: Snapshot) {
        val manager = AppWidgetManager.getInstance(context)

        val cardIds = runCatching {
            manager.getAppWidgetIds(Components.TRAFFIC_WIDGET_PROVIDER)
        }.getOrDefault(IntArray(0))
        if (cardIds.isNotEmpty()) {
            val views = buildCardViews(context, snapshot)
            manager.updateAppWidget(cardIds, views)
        }

        val compactIds = runCatching {
            manager.getAppWidgetIds(Components.COMPACT_WIDGET_PROVIDER)
        }.getOrDefault(IntArray(0))
        if (compactIds.isNotEmpty()) {
            val views = buildCompactViews(context, snapshot)
            manager.updateAppWidget(compactIds, views)
        }
    }

    private fun togglePendingIntent(context: Context): PendingIntent {
        val intent = Intent(Intents.ACTION_WIDGET_TOGGLE)
            .setComponent(Components.TRAFFIC_WIDGET_PROVIDER)
        return PendingIntent.getBroadcast(
            context,
            REQ_TOGGLE,
            intent,
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )
    }

    private fun contentPendingIntent(context: Context, running: Boolean): PendingIntent {
        return if (running) {
            val intent = Intent()
                .setComponent(Components.TRAFFIC_STATS_ACTIVITY)
                .putExtra(Intents.EXTRA_OPEN_CURRENT_SESSION, true)
                .setFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            PendingIntent.getActivity(
                context,
                REQ_OPEN_SESSION,
                intent,
                pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            val intent = Intent()
                .setComponent(Components.MAIN_ACTIVITY)
                .setFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            PendingIntent.getActivity(
                context,
                REQ_OPEN_MAIN,
                intent,
                pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
    }

    private fun buildCardViews(context: Context, snapshot: Snapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_card)
        val isRunning = snapshot.mode == Mode.Running
        val isBusy = snapshot.mode == Mode.Starting || snapshot.mode == Mode.Stopping

        val dotRes = when (snapshot.mode) {
            Mode.Running -> R.drawable.bg_widget_dot_on
            Mode.Starting, Mode.Stopping -> R.drawable.bg_widget_dot_busy
            Mode.Stopped -> R.drawable.bg_widget_dot_off
        }
        views.setImageViewResource(R.id.widget_status_dot, dotRes)

        val statusTitle = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_status_running)
            Mode.Starting -> context.getString(R.string.widget_status_starting)
            Mode.Stopping -> context.getString(R.string.widget_status_stopping)
            Mode.Stopped -> context.getString(R.string.widget_status_stopped)
        }
        views.setTextViewText(R.id.widget_status_title, statusTitle)
        views.setTextViewText(
            R.id.widget_node_subtitle,
            context.getString(R.string.format_widget_node, snapshot.nodeLabel),
        )

        val switchBg = if (isRunning) R.drawable.bg_widget_switch_on else R.drawable.bg_widget_switch_off
        val switchTextColor = ContextCompat.getColor(
            context,
            if (isRunning) R.color.widget_switch_on_text else R.color.widget_switch_off_text,
        )
        val switchText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_btn_stop)
            Mode.Starting, Mode.Stopping -> context.getString(R.string.widget_btn_busy)
            Mode.Stopped -> context.getString(R.string.widget_btn_start)
        }
        views.setInt(R.id.widget_toggle_btn, "setBackgroundResource", switchBg)
        views.setTextColor(R.id.widget_toggle_text, switchTextColor)
        views.setTextViewText(R.id.widget_toggle_text, switchText)

        if (isRunning) {
            views.setViewVisibility(R.id.widget_stopped_container, View.GONE)
            views.setViewVisibility(R.id.widget_running_container, View.VISIBLE)

            val upSpeed = "↑ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyUpNow)}/s"
            val downSpeed = "↓ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyDownNow)}/s"
            views.setTextViewText(R.id.widget_speed_up, upSpeed)
            views.setTextViewText(R.id.widget_speed_down, downSpeed)
            views.setTextViewText(R.id.widget_session_proxy_total, formatTrafficBytes(snapshot.proxyTotal))
            views.setTextViewText(
                R.id.widget_session_direct_total,
                context.getString(R.string.format_widget_direct, formatTrafficBytes(snapshot.directTotal)),
            )
        } else {
            views.setViewVisibility(R.id.widget_running_container, View.GONE)
            views.setViewVisibility(R.id.widget_stopped_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_today_proxy_value,
                formatTrafficBytes(snapshot.todayProxyTotal),
            )
        }

        val contentPi = contentPendingIntent(context, isRunning)
        views.setOnClickPendingIntent(R.id.widget_header_area, contentPi)
        views.setOnClickPendingIntent(R.id.widget_body_area, contentPi)
        if (!isBusy) {
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePendingIntent(context))
        }

        return views
    }

    private fun buildCompactViews(context: Context, snapshot: Snapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_compact)
        val isRunning = snapshot.mode == Mode.Running
        val isBusy = snapshot.mode == Mode.Starting || snapshot.mode == Mode.Stopping

        val dotRes = when (snapshot.mode) {
            Mode.Running -> R.drawable.bg_widget_dot_on
            Mode.Starting, Mode.Stopping -> R.drawable.bg_widget_dot_busy
            Mode.Stopped -> R.drawable.bg_widget_dot_off
        }
        views.setImageViewResource(R.id.widget_status_dot, dotRes)

        val switchBg = if (isRunning) R.drawable.bg_widget_switch_on else R.drawable.bg_widget_switch_off
        val switchTextColor = ContextCompat.getColor(
            context,
            if (isRunning) R.color.widget_switch_on_text else R.color.widget_switch_off_text,
        )
        val switchText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_btn_stop)
            Mode.Starting, Mode.Stopping -> context.getString(R.string.widget_btn_busy)
            Mode.Stopped -> context.getString(R.string.widget_btn_start)
        }
        views.setInt(R.id.widget_toggle_btn, "setBackgroundResource", switchBg)
        views.setTextColor(R.id.widget_toggle_text, switchTextColor)
        views.setTextViewText(R.id.widget_toggle_text, switchText)

        when (snapshot.mode) {
            Mode.Running -> {
                val up = SuperIslandHelper.formatCompactSpeed(snapshot.proxyUpNow)
                val down = SuperIslandHelper.formatCompactSpeed(snapshot.proxyDownNow)
                views.setTextViewText(R.id.widget_compact_primary, "↑${up}/s  ↓${down}/s")
                views.setTextViewText(
                    R.id.widget_compact_secondary,
                    context.getString(
                        R.string.format_widget_compact_running,
                        formatTrafficBytes(snapshot.proxyTotal),
                        formatTrafficBytes(snapshot.directTotal),
                    ),
                )
            }
            Mode.Starting -> {
                views.setTextViewText(R.id.widget_compact_primary, context.getString(R.string.widget_status_starting))
                views.setTextViewText(R.id.widget_compact_secondary, snapshot.nodeLabel)
            }
            Mode.Stopping -> {
                views.setTextViewText(R.id.widget_compact_primary, context.getString(R.string.widget_status_stopping))
                views.setTextViewText(R.id.widget_compact_secondary, snapshot.nodeLabel)
            }
            Mode.Stopped -> {
                views.setTextViewText(R.id.widget_compact_primary, context.getString(R.string.widget_status_stopped))
                views.setTextViewText(
                    R.id.widget_compact_secondary,
                    context.getString(
                        R.string.format_widget_compact_stopped,
                        formatTrafficBytes(snapshot.todayProxyTotal),
                        snapshot.nodeLabel,
                    ),
                )
            }
        }

        views.setOnClickPendingIntent(R.id.widget_body_area, contentPendingIntent(context, isRunning))
        if (!isBusy) {
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePendingIntent(context))
        }

        return views
    }
}
