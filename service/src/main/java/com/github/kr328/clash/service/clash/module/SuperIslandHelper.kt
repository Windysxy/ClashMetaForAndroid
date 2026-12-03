package com.github.kr328.clash.service.clash.module

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.getSystemService
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.model.SuperIslandDisplayMode
import org.json.JSONObject
import java.util.Locale

object SuperIslandHelper {
    private const val ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS =
        "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val MIUI_FOCUS_PARAM = "miui.focus.param"
    private const val MIUI_FOCUS_PICS = "miui.focus.pics"
    private const val PIC_KEY_LOGO = "miui.focus.pic_logo"

    fun formatCompactSpeed(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.1fG", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1fM", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.1fK", safe / 1024.0)
            else -> "${safe}B"
        }
    }

    fun formatCompactTotal(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.1fG", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1fM", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.0fK", safe / 1024.0)
            else -> "${safe}B"
        }
    }

    private const val ZERO_WIDTH_SPACE = "\u200B"

    fun buildShortCriticalText(
        displayMode: SuperIslandDisplayMode,
        proxyTotal: Long,
    ): String {
        return when (displayMode) {
            SuperIslandDisplayMode.IconOnly -> ZERO_WIDTH_SPACE
            SuperIslandDisplayMode.ProxyTraffic -> formatTrafficBytes(proxyTotal)
        }
    }

    private fun setShortCriticalTextCompat(builder: Notification.Builder, text: String) {
        val applied = runCatching {
            Notification.Builder::class.java
                .getMethod("setShortCriticalText", String::class.java)
                .invoke(builder, text)
            true
        }.getOrDefault(false)
        if (!applied) {
            runCatching {
                Notification.Builder::class.java
                    .getMethod("setShortCriticalText", CharSequence::class.java)
                    .invoke(builder, text)
            }
        }
    }

    fun canPostPromotedNotifications(context: Context): Boolean {
        val nm = context.getSystemService<NotificationManager>() ?: return false
        return runCatching {
            val method = NotificationManager::class.java.getMethod("canPostPromotedNotifications")
            (method.invoke(nm) as? Boolean) == true
        }.getOrDefault(false)
    }

    fun canShowXiaomiFocus(context: Context): Boolean {
        return runCatching {
            val uri = Uri.parse("content://miui.statusbar.notification.public")
            val extras = Bundle().apply {
                putString("package", context.packageName)
            }
            val result = context.contentResolver.call(uri, "canShowFocus", null, extras)
            result?.getBoolean("canShowFocus", false) == true
        }.getOrDefault(false)
    }

    fun createPromotionSettingsIntent(context: Context): Intent {
        val promotionIntent = Intent(ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        return if (promotionIntent.resolveActivity(context.packageManager) != null) {
            promotionIntent
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
    }

    fun applySuperIsland(
        context: Context,
        builder: Notification.Builder,
        displayMode: SuperIslandDisplayMode,
        proxyUpNow: Long,
        proxyDownNow: Long,
        proxyUpTotal: Long,
        proxyDownTotal: Long,
    ) {
        val proxyTotal = proxyUpTotal + proxyDownTotal
        val speedUpCompact = formatCompactSpeed(proxyUpNow)
        val speedDownCompact = formatCompactSpeed(proxyDownNow)
        val totalFormatted = formatTrafficBytes(proxyTotal)
        val upTotalFormatted = formatTrafficBytes(proxyUpTotal)
        val downTotalFormatted = formatTrafficBytes(proxyDownTotal)

        val shortText = buildShortCriticalText(displayMode, proxyTotal)

        // 1. Android 16+ Live Updates (Promoted Ongoing Notifications / HyperOS Super Island bridge)
        val extras = Bundle().apply {
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }
        setShortCriticalTextCompat(builder, shortText)

        // 2. Xiaomi HyperOS Focus Notification & Super Island payload
        val tickerText = context.getString(
            R.string.clash_notification_proxy_inline,
            "${speedUpCompact}/s",
            "${speedDownCompact}/s",
            totalFormatted,
        )
        val totalTitle = context.getString(R.string.clash_notification_proxy_session_sub, totalFormatted)
        val upDownDetail = "↑ $upTotalFormatted · ↓ $downTotalFormatted"

        val picLogoObj = JSONObject().apply {
            put("type", 1)
            put("pic", PIC_KEY_LOGO)
        }

        val bigIslandArea = JSONObject().apply {
            when (displayMode) {
                SuperIslandDisplayMode.IconOnly -> {
                    put(
                        "imageTextInfoLeft",
                        JSONObject().apply {
                            put("type", 1)
                            put("picInfo", picLogoObj)
                        }
                    )
                }
                SuperIslandDisplayMode.ProxyTraffic -> {
                    put(
                        "imageTextInfoLeft",
                        JSONObject().apply {
                            put("type", 1)
                            put("picInfo", picLogoObj)
                        }
                    )
                    put(
                        "imageTextInfoRight",
                        JSONObject().apply {
                            put("type", 2)
                            put(
                                "textInfo",
                                JSONObject().apply {
                                    put("title", totalFormatted)
                                    put("content", context.getString(R.string.clash_island_total_label))
                                    put("useHighLight", true)
                                }
                            )
                        }
                    )
                }
            }
        }

        val smallIslandArea = JSONObject().apply {
            put("picInfo", picLogoObj)
        }

        val paramIsland = JSONObject().apply {
            put("islandProperty", 1)
            put("bigIslandArea", bigIslandArea)
            put("smallIslandArea", smallIslandArea)
        }

        val baseInfo = JSONObject().apply {
            put("type", 2)
            put("title", totalTitle)
            put("content", tickerText)
            put("subTitle", upDownDetail)
        }

        val paramV2 = JSONObject().apply {
            put("protocol", 1)
            put("business", "clash_proxy")
            put("enableFloat", false)
            put("islandFirstFloat", false)
            put("updatable", true)
            put("ticker", if (displayMode == SuperIslandDisplayMode.IconOnly) "" else totalTitle)
            put("tickerPic", PIC_KEY_LOGO)
            put("aodTitle", totalTitle)
            put("aodPic", PIC_KEY_LOGO)
            put("baseInfo", baseInfo)
            put("param_island", paramIsland)
        }

        val rootJson = JSONObject().apply {
            put("param_v2", paramV2)
        }

        extras.putString(MIUI_FOCUS_PARAM, rootJson.toString())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pics = Bundle().apply {
                putParcelable(PIC_KEY_LOGO, Icon.createWithResource(context, R.drawable.ic_logo_service))
            }
            extras.putBundle(MIUI_FOCUS_PICS, pics)
        }

        builder.addExtras(extras)
    }
}
