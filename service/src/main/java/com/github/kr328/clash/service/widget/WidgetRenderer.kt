package com.github.kr328.clash.service.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.util.SizeF
import android.util.TypedValue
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
import kotlin.math.roundToInt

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

    private data class WidgetSize(
        val widthDp: Int,
        val heightDp: Int,
    )

    fun hasAnyWidget(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        val cardIds = runCatching { manager.getAppWidgetIds(Components.TRAFFIC_WIDGET_PROVIDER) }.getOrNull()
        if (cardIds != null && cardIds.isNotEmpty()) return true
        val compactIds = runCatching { manager.getAppWidgetIds(Components.COMPACT_WIDGET_PROVIDER) }.getOrNull()
        if (compactIds != null && compactIds.isNotEmpty()) return true
        val miniIds = runCatching { manager.getAppWidgetIds(Components.MINI_WIDGET_PROVIDER) }.getOrNull()
        return miniIds != null && miniIds.isNotEmpty()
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
        val isTablet = context.resources.configuration.smallestScreenWidthDp >= 600

        val cardIds = runCatching {
            manager.getAppWidgetIds(Components.TRAFFIC_WIDGET_PROVIDER)
        }.getOrDefault(IntArray(0))
        if (cardIds.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val responsiveCard = RemoteViews(
                    mapOf(
                        SizeF(140f, 72f) to buildStandardCardViews(context, snapshot, scale = 1.0f),
                        SizeF(380f, 165f) to buildStandardCardViews(context, snapshot, scale = 1.14f),
                        SizeF(240f, 220f) to buildSquareCardViews(context, snapshot),
                        SizeF(480f, 220f) to buildWideCardViews(context, snapshot),
                    )
                )
                manager.updateAppWidget(cardIds, responsiveCard)
            } else {
                for (appWidgetId in cardIds) {
                    val size = resolveWidgetSize(
                        context = context,
                        manager = manager,
                        appWidgetId = appWidgetId,
                        defaultWidthDp = if (isTablet) 340 else 270,
                        defaultHeightDp = if (isTablet) 155 else 125,
                    )
                    val views = when {
                        size.heightDp >= 220 && size.widthDp >= 480 -> buildWideCardViews(context, snapshot)
                        size.heightDp >= 220 -> buildSquareCardViews(context, snapshot)
                        size.widthDp >= 380 && size.heightDp >= 165 -> buildStandardCardViews(context, snapshot, scale = 1.14f)
                        else -> buildStandardCardViews(context, snapshot, scale = 1.0f)
                    }
                    manager.updateAppWidget(appWidgetId, views)
                }
            }
        }

        val compactIds = runCatching {
            manager.getAppWidgetIds(Components.COMPACT_WIDGET_PROVIDER)
        }.getOrDefault(IntArray(0))
        if (compactIds.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val responsiveCompact = RemoteViews(
                    mapOf(
                        SizeF(120f, 44f) to buildSlimCompactViews(context, snapshot),
                        SizeF(160f, 96f) to buildTallCompactViews(context, snapshot, scale = 1.0f),
                        SizeF(300f, 130f) to buildTallCompactViews(context, snapshot, scale = 1.14f),
                    )
                )
                manager.updateAppWidget(compactIds, responsiveCompact)
            } else {
                for (appWidgetId in compactIds) {
                    val size = resolveWidgetSize(
                        context = context,
                        manager = manager,
                        appWidgetId = appWidgetId,
                        defaultWidthDp = if (isTablet) 320 else 260,
                        defaultHeightDp = if (isTablet) 140 else 64,
                    )
                    val views = when {
                        size.heightDp >= 130 && size.widthDp >= 300 -> buildTallCompactViews(context, snapshot, scale = 1.14f)
                        size.heightDp >= 96 -> buildTallCompactViews(context, snapshot, scale = 1.0f)
                        else -> buildSlimCompactViews(context, snapshot)
                    }
                    manager.updateAppWidget(appWidgetId, views)
                }
            }
        }

        val miniIds = runCatching {
            manager.getAppWidgetIds(Components.MINI_WIDGET_PROVIDER)
        }.getOrDefault(IntArray(0))
        if (miniIds.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val responsiveMini = RemoteViews(
                    mapOf(
                        SizeF(56f, 56f) to buildTinyMiniViews(context, snapshot),
                        SizeF(112f, 112f) to buildMiniCardViews(context, snapshot, scale = 1.0f),
                        SizeF(150f, 145f) to buildMiniCardViews(context, snapshot, scale = 1.12f),
                        SizeF(280f, 130f) to buildStandardCardViews(context, snapshot, scale = 1.12f),
                    )
                )
                manager.updateAppWidget(miniIds, responsiveMini)
            } else {
                for (appWidgetId in miniIds) {
                    val size = resolveWidgetSize(
                        context = context,
                        manager = manager,
                        appWidgetId = appWidgetId,
                        defaultWidthDp = if (isTablet) 160 else 72,
                        defaultHeightDp = if (isTablet) 155 else 72,
                    )
                    val views = when {
                        size.widthDp >= 280 && size.heightDp >= 130 -> buildStandardCardViews(context, snapshot, scale = 1.12f)
                        size.widthDp >= 150 && size.heightDp >= 145 -> buildMiniCardViews(context, snapshot, scale = 1.12f)
                        size.widthDp >= 112 && size.heightDp >= 112 -> buildMiniCardViews(context, snapshot, scale = 1.0f)
                        else -> buildTinyMiniViews(context, snapshot)
                    }
                    manager.updateAppWidget(appWidgetId, views)
                }
            }
        }
    }

    private fun resolveWidgetSize(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        defaultWidthDp: Int,
        defaultHeightDp: Int,
    ): WidgetSize {
        val options = runCatching { manager.getAppWidgetOptions(appWidgetId) }.getOrNull()
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        val maxW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) ?: 0
        val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        val maxH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0

        val width = if (isLandscape) {
            if (maxW > 0) maxW else minW
        } else {
            if (minW > 0) minW else maxW
        }
        val height = if (isLandscape) {
            if (minH > 0) minH else maxH
        } else {
            if (maxH > 0) maxH else minH
        }

        return WidgetSize(
            widthDp = if (width > 0) width else defaultWidthDp,
            heightDp = if (height > 0) height else defaultHeightDp,
        )
    }

    private fun Context.dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics,
        ).roundToInt()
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

    private fun bindHeaderAndSwitch(
        context: Context,
        views: RemoteViews,
        snapshot: Snapshot,
    ) {
        val isRunning = snapshot.mode == Mode.Running
        val isBusy = snapshot.mode == Mode.Starting || snapshot.mode == Mode.Stopping

        val dotRes = when (snapshot.mode) {
            Mode.Running -> R.drawable.bg_widget_dot_on_accent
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

        val switchBg = if (isRunning) R.drawable.bg_widget_switch_stop else R.drawable.bg_widget_switch_off
        val switchTextColor = ContextCompat.getColor(
            context,
            if (isRunning) R.color.widget_switch_stop_text else R.color.widget_switch_off_text,
        )
        val switchText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_btn_stop)
            Mode.Starting, Mode.Stopping -> context.getString(R.string.widget_btn_busy)
            Mode.Stopped -> context.getString(R.string.widget_btn_start)
        }
        views.setInt(R.id.widget_toggle_btn, "setBackgroundResource", switchBg)
        views.setTextColor(R.id.widget_toggle_text, switchTextColor)
        views.setTextViewText(R.id.widget_toggle_text, switchText)

        val contentPi = contentPendingIntent(context, isRunning)
        views.setOnClickPendingIntent(R.id.widget_header_area, contentPi)
        views.setOnClickPendingIntent(R.id.widget_body_area, contentPi)
        if (!isBusy) {
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePendingIntent(context))
        }
    }

    private fun buildStandardCardViews(
        context: Context,
        snapshot: Snapshot,
        scale: Float,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_card)
        bindHeaderAndSwitch(context, views, snapshot)

        val rootPadH = context.dpToPx(14f * scale)
        val rootPadV = context.dpToPx(12f * scale)
        views.setViewPadding(R.id.widget_root, rootPadH, rootPadV, rootPadH, rootPadV)

        val tilePadH = context.dpToPx(12f * scale)
        val tilePadV = context.dpToPx(9f * scale)
        views.setViewPadding(R.id.widget_tile_speed, tilePadH, tilePadV, tilePadH, tilePadV)
        views.setViewPadding(R.id.widget_tile_session, tilePadH, tilePadV, tilePadH, tilePadV)
        views.setViewPadding(R.id.widget_stopped_container, tilePadH, tilePadV, tilePadH, tilePadV)

        val btnPadH = context.dpToPx(14f * scale)
        val btnPadV = context.dpToPx(7f * scale)
        views.setViewPadding(R.id.widget_toggle_btn, btnPadH, btnPadV, btnPadH, btnPadV)

        views.setTextViewTextSize(R.id.widget_status_title, TypedValue.COMPLEX_UNIT_SP, 14.5f * scale)
        views.setTextViewTextSize(R.id.widget_node_subtitle, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        views.setTextViewTextSize(R.id.widget_toggle_text, TypedValue.COMPLEX_UNIT_SP, 12f * scale)
        views.setTextViewTextSize(R.id.widget_label_speed, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        views.setTextViewTextSize(R.id.widget_label_session, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        views.setTextViewTextSize(R.id.widget_today_inline, TypedValue.COMPLEX_UNIT_SP, 10f * scale)
        views.setTextViewTextSize(R.id.widget_speed_up, TypedValue.COMPLEX_UNIT_SP, 14f * scale)
        views.setTextViewTextSize(R.id.widget_speed_down, TypedValue.COMPLEX_UNIT_SP, 14f * scale)
        views.setTextViewTextSize(R.id.widget_session_proxy_total, TypedValue.COMPLEX_UNIT_SP, 20f * scale)
        views.setTextViewTextSize(R.id.widget_session_direct_total, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        views.setTextViewTextSize(R.id.widget_stopped_label, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        views.setTextViewTextSize(R.id.widget_today_proxy_value, TypedValue.COMPLEX_UNIT_SP, 20f * scale)
        views.setTextViewTextSize(R.id.widget_stopped_hint, TypedValue.COMPLEX_UNIT_SP, 11f * scale)

        val isRunning = snapshot.mode == Mode.Running
        val effectiveToday = maxOf(snapshot.todayProxyTotal, snapshot.proxyTotal)

        if (isRunning) {
            views.setViewVisibility(R.id.widget_stopped_container, View.GONE)
            views.setViewVisibility(R.id.widget_running_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_speed_up,
                "↑ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyUpNow)}/s",
            )
            views.setTextViewText(
                R.id.widget_speed_down,
                "↓ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyDownNow)}/s",
            )
            views.setTextViewText(
                R.id.widget_session_proxy_total,
                formatTrafficBytes(snapshot.proxyTotal),
            )
            views.setTextViewText(
                R.id.widget_session_direct_total,
                context.getString(R.string.format_widget_direct, formatTrafficBytes(snapshot.directTotal)),
            )
            views.setTextViewText(
                R.id.widget_today_inline,
                context.getString(R.string.format_widget_today_inline, SuperIslandHelper.formatCompactTotal(effectiveToday)),
            )
        } else {
            views.setViewVisibility(R.id.widget_running_container, View.GONE)
            views.setViewVisibility(R.id.widget_stopped_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_today_proxy_value,
                formatTrafficBytes(snapshot.todayProxyTotal),
            )
        }

        return views
    }

    private fun buildSquareCardViews(
        context: Context,
        snapshot: Snapshot,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_card_square)
        bindHeaderAndSwitch(context, views, snapshot)

        val isRunning = snapshot.mode == Mode.Running
        val effectiveToday = maxOf(snapshot.todayProxyTotal, snapshot.proxyTotal)

        if (isRunning) {
            views.setViewVisibility(R.id.widget_stopped_container, View.GONE)
            views.setViewVisibility(R.id.widget_running_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_session_proxy_total,
                formatTrafficBytes(snapshot.proxyTotal),
            )
            views.setTextViewText(
                R.id.widget_session_direct_total,
                context.getString(R.string.format_widget_direct, formatTrafficBytes(snapshot.directTotal)),
            )
            views.setTextViewText(
                R.id.widget_speed_up,
                "↑ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyUpNow)}/s",
            )
            views.setTextViewText(
                R.id.widget_speed_down,
                "↓ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyDownNow)}/s",
            )
            views.setTextViewText(
                R.id.widget_running_today_total,
                formatTrafficBytes(effectiveToday),
            )
        } else {
            views.setViewVisibility(R.id.widget_running_container, View.GONE)
            views.setViewVisibility(R.id.widget_stopped_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_today_proxy_value,
                formatTrafficBytes(snapshot.todayProxyTotal),
            )
        }

        return views
    }

    private fun buildWideCardViews(
        context: Context,
        snapshot: Snapshot,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_card_wide)
        bindHeaderAndSwitch(context, views, snapshot)

        val isRunning = snapshot.mode == Mode.Running
        val effectiveToday = maxOf(snapshot.todayProxyTotal, snapshot.proxyTotal)

        if (isRunning) {
            views.setViewVisibility(R.id.widget_stopped_container, View.GONE)
            views.setViewVisibility(R.id.widget_running_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_session_proxy_total,
                formatTrafficBytes(snapshot.proxyTotal),
            )
            views.setTextViewText(
                R.id.widget_session_direct_total,
                context.getString(R.string.format_widget_direct, formatTrafficBytes(snapshot.directTotal)),
            )
            views.setTextViewText(
                R.id.widget_speed_up,
                "↑ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyUpNow)}/s",
            )
            views.setTextViewText(
                R.id.widget_speed_down,
                "↓ ${SuperIslandHelper.formatCompactSpeed(snapshot.proxyDownNow)}/s",
            )
            views.setTextViewText(
                R.id.widget_running_today_total,
                formatTrafficBytes(effectiveToday),
            )
        } else {
            views.setViewVisibility(R.id.widget_running_container, View.GONE)
            views.setViewVisibility(R.id.widget_stopped_container, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_today_proxy_value,
                formatTrafficBytes(snapshot.todayProxyTotal),
            )
        }

        return views
    }

    private fun bindCompactSwitchAndText(
        context: Context,
        views: RemoteViews,
        snapshot: Snapshot,
        includeHeaderClick: Boolean,
    ) {
        val isRunning = snapshot.mode == Mode.Running
        val isBusy = snapshot.mode == Mode.Starting || snapshot.mode == Mode.Stopping

        val dotRes = when (snapshot.mode) {
            Mode.Running -> R.drawable.bg_widget_dot_on_accent
            Mode.Starting, Mode.Stopping -> R.drawable.bg_widget_dot_busy
            Mode.Stopped -> R.drawable.bg_widget_dot_off
        }
        views.setImageViewResource(R.id.widget_status_dot, dotRes)

        val switchBg = if (isRunning) R.drawable.bg_widget_switch_stop else R.drawable.bg_widget_switch_off
        val switchTextColor = ContextCompat.getColor(
            context,
            if (isRunning) R.color.widget_switch_stop_text else R.color.widget_switch_off_text,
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
                views.setTextViewText(R.id.widget_compact_primary, "↑ ${up}/s   ↓ ${down}/s")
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

        val contentPi = contentPendingIntent(context, isRunning)
        if (includeHeaderClick) {
            views.setOnClickPendingIntent(R.id.widget_header_area, contentPi)
        }
        views.setOnClickPendingIntent(R.id.widget_body_area, contentPi)
        if (!isBusy) {
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePendingIntent(context))
        }
    }

    private fun buildSlimCompactViews(
        context: Context,
        snapshot: Snapshot,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_compact)
        views.setViewVisibility(R.id.widget_compact_eyebrow, View.GONE)
        bindCompactSwitchAndText(context, views, snapshot, includeHeaderClick = false)
        return views
    }

    private fun buildTallCompactViews(
        context: Context,
        snapshot: Snapshot,
        scale: Float,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_compact_tall)
        bindCompactSwitchAndText(context, views, snapshot, includeHeaderClick = true)

        val statusText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_status_running)
            Mode.Starting -> context.getString(R.string.widget_status_starting)
            Mode.Stopping -> context.getString(R.string.widget_status_stopping)
            Mode.Stopped -> context.getString(R.string.widget_status_stopped)
        }
        views.setTextViewText(R.id.widget_compact_eyebrow, "$statusText · ${snapshot.nodeLabel}")

        val rootPadH = context.dpToPx(15f * scale)
        val rootPadV = context.dpToPx(12f * scale)
        views.setViewPadding(R.id.widget_root, rootPadH, rootPadV, rootPadH, rootPadV)

        val bodyPadH = context.dpToPx(13f * scale)
        val bodyPadV = context.dpToPx(8f * scale)
        views.setViewPadding(R.id.widget_body_area, bodyPadH, bodyPadV, bodyPadH, bodyPadV)

        val btnPadH = context.dpToPx(14f * scale)
        val btnPadV = context.dpToPx(7f * scale)
        views.setViewPadding(R.id.widget_toggle_btn, btnPadH, btnPadV, btnPadH, btnPadV)

        views.setTextViewTextSize(R.id.widget_compact_eyebrow, TypedValue.COMPLEX_UNIT_SP, 14f * scale)
        views.setTextViewTextSize(R.id.widget_toggle_text, TypedValue.COMPLEX_UNIT_SP, 12.5f * scale)
        views.setTextViewTextSize(R.id.widget_compact_primary, TypedValue.COMPLEX_UNIT_SP, 16f * scale)
        views.setTextViewTextSize(R.id.widget_compact_secondary, TypedValue.COMPLEX_UNIT_SP, 12f * scale)

        return views
    }

    private fun buildMiniCardViews(
        context: Context,
        snapshot: Snapshot,
        scale: Float,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_mini)
        val isRunning = snapshot.mode == Mode.Running
        val isBusy = snapshot.mode == Mode.Starting || snapshot.mode == Mode.Stopping

        val rootPad = context.dpToPx(12f * scale)
        views.setViewPadding(R.id.widget_root, rootPad, rootPad, rootPad, rootPad)

        val bodyPadH = context.dpToPx(11f * scale)
        val bodyPadV = context.dpToPx(9f * scale)
        views.setViewPadding(R.id.widget_body_area, bodyPadH, bodyPadV, bodyPadH, bodyPadV)

        val btnPadH = context.dpToPx(10f * scale)
        val btnPadV = context.dpToPx(5f * scale)
        views.setViewPadding(R.id.widget_toggle_btn, btnPadH, btnPadV, btnPadH, btnPadV)

        views.setTextViewTextSize(R.id.widget_mini_status, TypedValue.COMPLEX_UNIT_SP, 13f * scale)
        views.setTextViewTextSize(R.id.widget_toggle_text, TypedValue.COMPLEX_UNIT_SP, 11.5f * scale)
        views.setTextViewTextSize(R.id.widget_mini_label, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        views.setTextViewTextSize(R.id.widget_mini_value, TypedValue.COMPLEX_UNIT_SP, 20f * scale)
        views.setTextViewTextSize(R.id.widget_mini_sub, TypedValue.COMPLEX_UNIT_SP, 11f * scale)

        val dotRes = when (snapshot.mode) {
            Mode.Running -> R.drawable.bg_widget_dot_on_accent
            Mode.Starting, Mode.Stopping -> R.drawable.bg_widget_dot_busy
            Mode.Stopped -> R.drawable.bg_widget_dot_off
        }
        views.setImageViewResource(R.id.widget_status_dot, dotRes)

        val statusText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_status_running)
            Mode.Starting -> context.getString(R.string.widget_status_starting)
            Mode.Stopping -> context.getString(R.string.widget_status_stopping)
            Mode.Stopped -> context.getString(R.string.widget_status_stopped_short)
        }
        views.setTextViewText(R.id.widget_mini_status, statusText)

        val switchBg = if (isRunning) R.drawable.bg_widget_switch_stop else R.drawable.bg_widget_switch_off
        val switchTextColor = ContextCompat.getColor(
            context,
            if (isRunning) R.color.widget_switch_stop_text else R.color.widget_switch_off_text,
        )
        val switchText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_btn_stop_short)
            Mode.Starting, Mode.Stopping -> context.getString(R.string.widget_btn_busy)
            Mode.Stopped -> context.getString(R.string.widget_btn_start_short)
        }
        views.setInt(R.id.widget_toggle_btn, "setBackgroundResource", switchBg)
        views.setTextColor(R.id.widget_toggle_text, switchTextColor)
        views.setTextViewText(R.id.widget_toggle_text, switchText)

        val bodyBg = if (isRunning) R.drawable.bg_widget_tile_accent else R.drawable.bg_widget_tile
        views.setInt(R.id.widget_body_area, "setBackgroundResource", bodyBg)

        if (isRunning) {
            val up = SuperIslandHelper.formatCompactSpeed(snapshot.proxyUpNow)
            val down = SuperIslandHelper.formatCompactSpeed(snapshot.proxyDownNow)
            views.setTextViewText(R.id.widget_mini_label, context.getString(R.string.widget_label_session_proxy))
            views.setTextViewText(R.id.widget_mini_value, formatTrafficBytes(snapshot.proxyTotal))
            views.setTextColor(R.id.widget_mini_value, ContextCompat.getColor(context, R.color.widget_accent))
            views.setTextViewText(R.id.widget_mini_sub, "↑$up  ↓$down")
        } else {
            views.setTextViewText(R.id.widget_mini_label, context.getString(R.string.widget_label_today_proxy))
            views.setTextViewText(R.id.widget_mini_value, formatTrafficBytes(snapshot.todayProxyTotal))
            views.setTextColor(R.id.widget_mini_value, ContextCompat.getColor(context, R.color.widget_title))
            views.setTextViewText(R.id.widget_mini_sub, snapshot.nodeLabel)
        }

        val contentPi = contentPendingIntent(context, isRunning)
        views.setOnClickPendingIntent(R.id.widget_header_area, contentPi)
        views.setOnClickPendingIntent(R.id.widget_body_area, contentPi)
        if (!isBusy) {
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePendingIntent(context))
        }

        return views
    }

    private fun buildTinyMiniViews(
        context: Context,
        snapshot: Snapshot,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_traffic_mini_tiny)
        val isRunning = snapshot.mode == Mode.Running
        val isBusy = snapshot.mode == Mode.Starting || snapshot.mode == Mode.Stopping

        val dotRes = when (snapshot.mode) {
            Mode.Running -> R.drawable.bg_widget_dot_on_accent
            Mode.Starting, Mode.Stopping -> R.drawable.bg_widget_dot_busy
            Mode.Stopped -> R.drawable.bg_widget_dot_off
        }
        views.setImageViewResource(R.id.widget_status_dot, dotRes)

        val bgRes = if (isRunning) R.drawable.bg_widget_mini_on else R.drawable.bg_widget_card
        views.setInt(R.id.widget_toggle_btn, "setBackgroundResource", bgRes)

        val statusText = when (snapshot.mode) {
            Mode.Running -> context.getString(R.string.widget_status_running)
            Mode.Starting -> context.getString(R.string.widget_status_starting)
            Mode.Stopping -> context.getString(R.string.widget_status_stopping)
            Mode.Stopped -> context.getString(R.string.widget_status_stopped_short)
        }
        views.setTextViewText(R.id.widget_mini_status, statusText)
        views.setTextColor(
            R.id.widget_mini_status,
            ContextCompat.getColor(
                context,
                if (isRunning) R.color.widget_switch_on_text else R.color.widget_secondary,
            ),
        )

        val primaryText = when (snapshot.mode) {
            Mode.Running -> SuperIslandHelper.formatCompactTotal(snapshot.proxyTotal)
            Mode.Starting, Mode.Stopping -> context.getString(R.string.widget_btn_busy)
            Mode.Stopped -> context.getString(R.string.widget_btn_start_short)
        }
        val valueSp = when {
            primaryText.length >= 6 -> 11.5f
            primaryText.length >= 5 -> 12.5f
            else -> 13.5f
        }
        views.setTextViewTextSize(R.id.widget_mini_value, TypedValue.COMPLEX_UNIT_SP, valueSp)
        views.setTextViewText(R.id.widget_mini_value, primaryText)
        views.setTextColor(
            R.id.widget_mini_value,
            ContextCompat.getColor(
                context,
                if (isRunning) R.color.widget_switch_on_text else R.color.widget_title,
            ),
        )

        if (!isBusy) {
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePendingIntent(context))
        }

        return views
    }
}
