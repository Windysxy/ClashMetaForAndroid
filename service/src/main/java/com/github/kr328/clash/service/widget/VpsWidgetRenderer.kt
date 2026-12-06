package com.github.kr328.clash.service.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.vps.KiwiVmConfigStore
import com.github.kr328.clash.service.vps.VpsAccountConfig
import com.github.kr328.clash.service.vps.VpsStatusSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

object VpsWidgetRenderer {
    private const val REQ_OPEN_VPS = 42001
    private const val REQ_REFRESH_VPS = 42002

    enum class WidgetTier {
        Slim,
        Horizontal,
        Square,
        Wide,
    }

    private data class WidgetState(
        val account: VpsAccountConfig?,
        val snapshot: VpsStatusSnapshot?,
        val refreshing: Boolean,
    )

    private data class WidgetSize(
        val widthDp: Int,
        val heightDp: Int,
    )

    fun resolveTierForSize(widthDp: Int, heightDp: Int): WidgetTier = when {
        heightDp < 115 -> WidgetTier.Slim
        heightDp >= 160 && widthDp >= 420 -> WidgetTier.Wide
        heightDp >= 160 -> WidgetTier.Square
        else -> WidgetTier.Horizontal
    }

    fun buildRemoteViewsForSize(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        account: VpsAccountConfig?,
        snapshot: VpsStatusSnapshot?,
        refreshing: Boolean = false,
    ): RemoteViews {
        val state = WidgetState(account = account, snapshot = snapshot, refreshing = refreshing)
        return when (resolveTierForSize(widthDp, heightDp)) {
            WidgetTier.Slim -> buildSlimViews(context, state)
            WidgetTier.Horizontal -> buildStandardViews(context, state)
            WidgetTier.Square -> buildSquareViews(context, state, compact = widthDp < 260)
            WidgetTier.Wide -> buildWideViews(context, state)
        }
    }

    fun hasAnyWidget(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        val ids = runCatching {
            manager.getAppWidgetIds(Components.VPS_WIDGET_PROVIDER)
        }.getOrNull()
        return ids != null && ids.isNotEmpty()
    }

    fun updateAllWidgets(context: Context, refreshing: Boolean = false) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = runCatching {
            manager.getAppWidgetIds(Components.VPS_WIDGET_PROVIDER)
        }.getOrDefault(IntArray(0))
        if (ids.isEmpty()) return

        val store = KiwiVmConfigStore(context)
        val account = store.resolveSelectedAccount()
        val snapshot = account?.let { store.loadSnapshot(it.id) }
        val state = WidgetState(
            account = account,
            snapshot = snapshot,
            refreshing = refreshing,
        )

        val isTablet = context.resources.configuration.smallestScreenWidthDp >= 600
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val responsive = RemoteViews(
                mapOf(
                    SizeF(140f, 60f) to buildSlimViews(context, state),
                    SizeF(140f, 115f) to buildStandardViews(context, state),
                    SizeF(150f, 160f) to buildSquareViews(context, state, compact = true),
                    SizeF(260f, 160f) to buildSquareViews(context, state, compact = false),
                    SizeF(420f, 160f) to buildWideViews(context, state),
                )
            )
            manager.updateAppWidget(ids, responsive)
        } else {
            for (appWidgetId in ids) {
                val size = resolveWidgetSize(
                    context = context,
                    manager = manager,
                    appWidgetId = appWidgetId,
                    defaultWidthDp = if (isTablet) 340 else 270,
                    defaultHeightDp = if (isTablet) 155 else 125,
                )
                val views = buildRemoteViewsForSize(
                    context = context,
                    widthDp = size.widthDp,
                    heightDp = size.heightDp,
                    account = account,
                    snapshot = snapshot,
                    refreshing = refreshing,
                )
                manager.updateAppWidget(appWidgetId, views)
            }
        }
    }

    private fun buildSlimViews(
        context: Context,
        state: WidgetState,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_vps_status_slim)
        bindCommonHeaderAndEmpty(context, views, state)

        val snap = state.snapshot
        if (state.account != null && snap != null) {
            bindBandwidth(context, views, snap)
            val alert = firstAlertLabel(context, snap)
            val remText = "${context.getString(R.string.widget_vps_label_remaining)} ${formatTrafficBytes(snap.remainingBytes)}"
            val load = formatLoadShort(snap.loadAverage)
            val meta = when {
                alert != null -> "$remText · $alert"
                load != "--" -> "$remText · Load $load"
                else -> remText
            }
            views.setTextViewText(R.id.vps_widget_meta_line, meta)
            if (snap.hasAnyAlert) {
                views.setTextColor(
                    R.id.vps_widget_meta_line,
                    ContextCompat.getColor(context, R.color.widget_danger),
                )
            } else {
                views.setTextColor(
                    R.id.vps_widget_meta_line,
                    ContextCompat.getColor(context, R.color.widget_secondary),
                )
            }
        }

        bindClickIntents(context, views)
        return views
    }

    private fun buildStandardViews(
        context: Context,
        state: WidgetState,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_vps_status)
        bindCommonHeaderAndEmpty(context, views, state)

        val snap = state.snapshot
        if (state.account != null && snap != null) {
            bindBandwidth(context, views, snap)
            views.setTextViewText(R.id.vps_widget_remaining_value, formatTrafficBytes(snap.remainingBytes))

            val alert = firstAlertLabel(context, snap)
            val load = formatLoadShort(snap.loadAverage)
            val metaLine = when {
                alert != null -> alert
                load != "--" -> "Load $load"
                else -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snap.fetchedAtMs))
            }
            views.setTextViewText(R.id.vps_widget_meta_line, metaLine)
            if (snap.hasAnyAlert) {
                views.setTextColor(
                    R.id.vps_widget_meta_line,
                    ContextCompat.getColor(context, R.color.widget_danger),
                )
            } else {
                views.setTextColor(
                    R.id.vps_widget_meta_line,
                    ContextCompat.getColor(context, R.color.widget_secondary),
                )
            }
        }

        bindClickIntents(context, views)
        return views
    }

    private fun buildSquareViews(
        context: Context,
        state: WidgetState,
        compact: Boolean,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_vps_status_square)
        bindCommonHeaderAndEmpty(context, views, state)

        if (compact) {
            val padH = dpToPx(context, 10)
            val padV = dpToPx(context, 9)
            views.setViewPadding(R.id.vps_widget_root, padH, padV, padH, padV)
        }

        val snap = state.snapshot
        if (state.account != null && snap != null) {
            bindBandwidth(context, views, snap)

            if (compact) {
                // Keep empty text with weight=1 so label stays left and percent stays pinned right
                views.setViewVisibility(R.id.vps_widget_remaining_value, View.VISIBLE)
                views.setTextViewText(R.id.vps_widget_remaining_value, "")
            } else {
                views.setViewVisibility(R.id.vps_widget_remaining_value, View.VISIBLE)
                val remLine = "${context.getString(R.string.widget_vps_label_remaining)} ${formatTrafficBytes(snap.remainingBytes)}"
                views.setTextViewText(R.id.vps_widget_remaining_value, remLine)
            }

            val loadShort = formatLoadShort(snap.loadAverage)
            views.setTextViewText(R.id.vps_widget_load_value, loadShort)
            views.setTextViewText(
                R.id.vps_widget_ram_value,
                if (compact) formatRamUltraShort(snap) else formatRamCompact(context, snap),
            )
            views.setTextViewText(R.id.vps_widget_disk_value, formatDiskCompactValue(snap))

            val alert = firstAlertLabel(context, snap)
            if (alert != null) {
                views.setTextViewText(R.id.vps_widget_updated_text, alert)
                views.setTextColor(
                    R.id.vps_widget_updated_text,
                    ContextCompat.getColor(context, R.color.widget_danger),
                )
            } else {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snap.fetchedAtMs))
                val diskPct = formatDiskPctSuffix(snap)
                views.setTextViewText(
                    R.id.vps_widget_updated_text,
                    when {
                        compact && diskPct != null -> diskPct
                        diskPct != null -> "$diskPct · $timeStr"
                        else -> context.getString(R.string.format_widget_vps_updated, timeStr)
                    },
                )
                views.setTextColor(
                    R.id.vps_widget_updated_text,
                    ContextCompat.getColor(context, R.color.widget_secondary),
                )
            }
        }

        bindClickIntents(context, views)
        return views
    }

    private fun buildWideViews(context: Context, state: WidgetState): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_vps_status_wide)
        bindCommonHeaderAndEmpty(context, views, state)

        val snap = state.snapshot
        if (state.account != null && snap != null) {
            bindBandwidth(context, views, snap)

            val remLine = "${context.getString(R.string.widget_vps_label_remaining)} ${formatTrafficBytes(snap.remainingBytes)}"
            views.setTextViewText(R.id.vps_widget_remaining_value, remLine)

            views.setTextViewText(R.id.vps_widget_load_value, formatLoadShort(snap.loadAverage))
            views.setTextViewText(R.id.vps_widget_ram_value, formatRamShort(snap))
            views.setTextViewText(R.id.vps_widget_disk_value, formatDiskShort(snap))
            views.setTextViewText(R.id.vps_widget_reset_value, formatResetWithDate(context, snap.nextResetEpochSec))

            val alert = firstAlertLabel(context, snap)
            if (alert != null) {
                views.setTextViewText(R.id.vps_widget_updated_text, alert)
                views.setTextColor(
                    R.id.vps_widget_updated_text,
                    ContextCompat.getColor(context, R.color.widget_danger),
                )
            } else {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snap.fetchedAtMs))
                views.setTextViewText(R.id.vps_widget_updated_text, timeStr)
                views.setTextColor(
                    R.id.vps_widget_updated_text,
                    ContextCompat.getColor(context, R.color.widget_secondary),
                )
            }
        }

        bindClickIntents(context, views)
        return views
    }

    private fun bindCommonHeaderAndEmpty(
        context: Context,
        views: RemoteViews,
        state: WidgetState,
    ) {
        val acc = state.account
        val snap = state.snapshot

        if (acc == null) {
            views.setImageViewResource(R.id.vps_widget_status_dot, R.drawable.bg_widget_dot_off)
            views.setTextViewText(R.id.vps_widget_title, context.getString(R.string.widget_vps_title_default))
            views.setTextViewText(R.id.vps_widget_subtitle, context.getString(R.string.widget_vps_tap_to_setup))
            views.setViewVisibility(R.id.vps_widget_empty_container, View.VISIBLE)
            views.setViewVisibility(R.id.vps_widget_data_container, View.GONE)
            views.setTextViewText(R.id.vps_widget_empty_title, context.getString(R.string.widget_vps_unconfigured))
            views.setTextViewText(R.id.vps_widget_empty_hint, context.getString(R.string.widget_vps_tap_to_setup))
        } else if (snap == null) {
            views.setImageViewResource(
                R.id.vps_widget_status_dot,
                if (state.refreshing) R.drawable.bg_widget_dot_busy else R.drawable.bg_widget_dot_off,
            )
            views.setTextViewText(R.id.vps_widget_title, acc.displayName())
            views.setTextViewText(R.id.vps_widget_subtitle, "VEID ${acc.veid}")
            views.setViewVisibility(R.id.vps_widget_empty_container, View.VISIBLE)
            views.setViewVisibility(R.id.vps_widget_data_container, View.GONE)
            views.setTextViewText(R.id.vps_widget_empty_title, acc.displayName())
            views.setTextViewText(
                R.id.vps_widget_empty_hint,
                if (state.refreshing) context.getString(R.string.widget_vps_btn_refreshing)
                else context.getString(R.string.widget_vps_loading_data),
            )
        } else {
            val dotRes = when {
                state.refreshing -> R.drawable.bg_widget_dot_busy
                snap.suspended || snap.nullroutedIps.isNotEmpty() ||
                    snap.veStatus.equals("Stopped", ignoreCase = true) -> R.drawable.bg_widget_dot_alert
                snap.isCpuThrottled || snap.isDiskThrottled || snap.policyViolation -> R.drawable.bg_widget_dot_busy
                snap.veStatus.equals("Running", ignoreCase = true) -> R.drawable.bg_widget_dot_on
                else -> R.drawable.bg_widget_dot_on_accent
            }
            views.setImageViewResource(R.id.vps_widget_status_dot, dotRes)
            views.setTextViewText(R.id.vps_widget_title, cleanDisplayTitle(acc, snap.hostname))

            val subParts = listOfNotNull(
                snap.nodeLocation.takeIf { it.isNotEmpty() },
                formatResetShort(context, snap.nextResetEpochSec).takeIf { it != "--" },
            )
            views.setTextViewText(
                R.id.vps_widget_subtitle,
                subParts.joinToString(" · ").ifEmpty { "VEID ${acc.veid}" },
            )
            views.setViewVisibility(R.id.vps_widget_empty_container, View.GONE)
            views.setViewVisibility(R.id.vps_widget_data_container, View.VISIBLE)
        }

        // Refresh button style
        if (state.refreshing) {
            views.setInt(R.id.vps_widget_refresh_btn, "setBackgroundResource", R.drawable.bg_widget_switch_on)
            views.setTextColor(
                R.id.vps_widget_refresh_text,
                ContextCompat.getColor(context, R.color.widget_switch_on_text),
            )
            views.setTextViewText(R.id.vps_widget_refresh_text, context.getString(R.string.widget_vps_btn_refreshing))
        } else {
            views.setInt(R.id.vps_widget_refresh_btn, "setBackgroundResource", R.drawable.bg_widget_switch_off)
            views.setTextColor(
                R.id.vps_widget_refresh_text,
                ContextCompat.getColor(context, R.color.widget_switch_off_text),
            )
            views.setTextViewText(R.id.vps_widget_refresh_text, context.getString(R.string.widget_vps_btn_refresh))
        }
    }

    private fun bindBandwidth(
        context: Context,
        views: RemoteViews,
        snap: VpsStatusSnapshot,
    ) {
        val pct = snap.usagePercent
        val progressVal = (pct * 10.0).toInt().coerceIn(0, 1000)

        views.setTextViewText(R.id.vps_widget_bw_used, formatTrafficBytes(snap.usedBytes))
        views.setTextViewText(
            R.id.vps_widget_bw_total,
            context.getString(R.string.format_widget_vps_of, formatTrafficBytes(snap.totalBytes)),
        )
        views.setTextViewText(R.id.vps_widget_bw_percent, String.format(Locale.US, "%.1f%%", pct))

        val accentColorRes = when {
            pct >= 90.0 -> R.color.widget_danger
            pct >= 75.0 -> R.color.widget_warn
            else -> R.color.widget_accent
        }
        val color = ContextCompat.getColor(context, accentColorRes)
        views.setTextColor(R.id.vps_widget_bw_used, color)
        views.setTextColor(R.id.vps_widget_bw_percent, color)

        val showWarn = pct in 75.0..<90.0
        val showDanger = pct >= 90.0
        val showNormal = !showWarn && !showDanger

        views.setViewVisibility(R.id.vps_widget_progress_normal, if (showNormal) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.vps_widget_progress_warn, if (showWarn) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.vps_widget_progress_danger, if (showDanger) View.VISIBLE else View.GONE)

        if (showNormal) views.setProgressBar(R.id.vps_widget_progress_normal, 1000, progressVal, false)
        if (showWarn) views.setProgressBar(R.id.vps_widget_progress_warn, 1000, progressVal, false)
        if (showDanger) views.setProgressBar(R.id.vps_widget_progress_danger, 1000, progressVal, false)
    }

    private fun bindClickIntents(context: Context, views: RemoteViews) {
        val openVpsIntent = Intent().apply {
            component = Components.VPS_STATUS_ACTIVITY
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openVpsPending = PendingIntent.getActivity(
            context,
            REQ_OPEN_VPS,
            openVpsIntent,
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )

        val refreshIntent = Intent(Intents.ACTION_VPS_WIDGET_REFRESH).apply {
            component = Components.VPS_WIDGET_PROVIDER
        }
        val refreshPending = PendingIntent.getBroadcast(
            context,
            REQ_REFRESH_VPS,
            refreshIntent,
            pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT),
        )

        views.setOnClickPendingIntent(R.id.vps_widget_header_area, openVpsPending)
        views.setOnClickPendingIntent(R.id.vps_widget_body_area, openVpsPending)
        views.setOnClickPendingIntent(R.id.vps_widget_refresh_btn, refreshPending)
    }

    private fun buildCompactMetaLine(context: Context, snap: VpsStatusSnapshot): String {
        firstAlertLabel(context, snap)?.let { return it }
        val parts = ArrayList<String>(2)
        val load = formatLoadShort(snap.loadAverage)
        if (load != "--") {
            parts.add("Load $load")
        }
        val memUsed = snap.memUsedBytes
        if (memUsed != null && snap.planRamBytes > 0L) {
            val pct = (memUsed.toDouble() * 100.0 / snap.planRamBytes.toDouble()).toInt().coerceIn(0, 100)
            parts.add("${context.getString(R.string.widget_vps_label_ram)} $pct%")
        }
        if (parts.isEmpty()) {
            val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snap.fetchedAtMs))
            return context.getString(R.string.format_widget_vps_updated, timeStr)
        }
        return parts.joinToString(" · ")
    }

    private fun firstAlertLabel(context: Context, snap: VpsStatusSnapshot): String? = when {
        snap.suspended -> context.getString(R.string.widget_vps_alert_suspended)
        snap.nullroutedIps.isNotEmpty() -> context.getString(R.string.widget_vps_alert_nullroute)
        snap.isCpuThrottled || snap.isDiskThrottled -> context.getString(R.string.widget_vps_alert_throttled)
        else -> null
    }

    private fun formatLoadShort(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return "--"
        return clean.substringBefore("/").substringBefore(" ").ifEmpty { clean }
    }

    private fun cleanDisplayTitle(account: VpsAccountConfig, hostname: String): String {
        val custom = account.label.trim()
        if (custom.isNotEmpty()) return custom
        val shortHost = hostname.trim()
            .removeSuffix(".localdomain")
            .removeSuffix(".local")
            .trim()
        return shortHost.ifEmpty { "VEID ${account.veid}" }
    }

    private fun formatRamUltraShort(snap: VpsStatusSnapshot): String {
        val used = snap.memUsedBytes
        return if (used != null && snap.planRamBytes > 0L) {
            val pct = (used.toDouble() * 100.0 / snap.planRamBytes.toDouble()).toInt().coerceIn(0, 100)
            "$pct%"
        } else {
            ""
        }
    }

    private fun formatRamCompact(context: Context, snap: VpsStatusSnapshot): String {
        val used = snap.memUsedBytes
        return if (used != null && snap.planRamBytes > 0L) {
            val pct = (used.toDouble() * 100.0 / snap.planRamBytes.toDouble()).toInt().coerceIn(0, 100)
            "${context.getString(R.string.widget_vps_label_ram)} $pct%"
        } else if (snap.planRamBytes > 0L) {
            "${context.getString(R.string.widget_vps_label_ram)} ${formatTrafficBytes(snap.planRamBytes)}"
        } else {
            ""
        }
    }

    private fun formatDiskCompactValue(snap: VpsStatusSnapshot): String {
        val total = snap.effectiveDiskTotalBytes
        val used = snap.usedDiskBytes
        return when {
            used != null -> formatTrafficBytes(used)
            total > 0L -> formatTrafficBytes(total)
            else -> "--"
        }
    }

    private fun formatDiskPctSuffix(snap: VpsStatusSnapshot): String? {
        val total = snap.effectiveDiskTotalBytes
        val used = snap.usedDiskBytes ?: return null
        if (total <= 0L) return null
        val pct = (used.toDouble() * 100.0 / total.toDouble()).toInt().coerceIn(0, 100)
        return "$pct%"
    }

    private fun formatRamShort(snap: VpsStatusSnapshot): String {
        val used = snap.memUsedBytes
        return if (used != null && snap.planRamBytes > 0L) {
            val pct = (used.toDouble() * 100.0 / snap.planRamBytes.toDouble()).toInt().coerceIn(0, 100)
            "$pct% · ${formatTrafficBytes(used)}"
        } else if (snap.planRamBytes > 0L) {
            formatTrafficBytes(snap.planRamBytes)
        } else {
            "--"
        }
    }

    private fun formatDiskShort(snap: VpsStatusSnapshot): String {
        val total = snap.effectiveDiskTotalBytes
        val used = snap.usedDiskBytes
        return if (used != null && total > 0L) {
            val pct = (used.toDouble() * 100.0 / total.toDouble()).toInt().coerceIn(0, 100)
            "$pct% · ${formatTrafficBytes(used)}"
        } else if (total > 0L) {
            formatTrafficBytes(total)
        } else {
            "--"
        }
    }

    private fun formatResetShort(context: Context, nextResetEpochSec: Long): String {
        if (nextResetEpochSec <= 0L) return "--"
        val nowSec = System.currentTimeMillis() / 1000L
        val diffSec = nextResetEpochSec - nowSec
        return if (diffSec <= 0L) {
            context.getString(R.string.widget_vps_reset_today)
        } else {
            val days = ceil(diffSec.toDouble() / 86400.0).toInt().coerceAtLeast(1)
            context.getString(R.string.format_widget_vps_reset_days, days)
        }
    }

    private fun formatResetWithDate(context: Context, nextResetEpochSec: Long): String {
        if (nextResetEpochSec <= 0L) return "--"
        val dateStr = SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(nextResetEpochSec * 1000L))
        return "${formatResetShort(context, nextResetEpochSec)} ($dateStr)"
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
        val rawWidth = if (isLandscape) {
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) ?: 0
        } else {
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        }
        val rawHeight = if (isLandscape) {
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        } else {
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
        }
        return WidgetSize(
            widthDp = if (rawWidth > 0) rawWidth else defaultWidthDp,
            heightDp = if (rawHeight > 0) rawHeight else defaultHeightDp,
        )
    }

    private fun dpToPx(context: Context, dp: Int): Int {
        return (dp * context.resources.displayMetrics.density).roundToInt()
    }
}
