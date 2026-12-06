package com.github.kr328.clash.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.clash.module.LanDashboardModule
import com.github.kr328.clash.service.model.SuperIslandDisplayMode
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.sendLanDashboardChanged
import com.github.kr328.clash.service.util.sendSuperIslandChanged
import com.github.kr328.clash.service.util.sendWidgetSettingsChanged
import com.github.kr328.clash.service.vps.KiwiVmConfigStore
import com.github.kr328.clash.service.widget.VpsWidgetRenderer
import com.github.kr328.clash.service.widget.WidgetRenderer
import org.json.JSONArray
import org.json.JSONObject

class DebugBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle().apply {
            putString("json", JSONObject().put("ok", false).put("error", "null context").toString())
        }
        val payload = when (method) {
            "state" -> buildState(ctx)
            "set_pref" -> applyPref(ctx, arg)
            "routes" -> JSONObject().apply {
                put("ok", true)
                put("routes", JSONArray(DebugRouterActivity.SUPPORTED_ROUTES))
            }
            "verify_widget_matrix" -> WidgetMatrixVerifier.run(ctx, arg)
            else -> JSONObject().apply {
                put("ok", false)
                put("error", "Unknown debug method: $method (supported: state, set_pref, routes, verify_widget_matrix)")
            }
        }
        return Bundle().apply {
            putString("json", payload.toString())
        }
    }

    private fun buildState(ctx: android.content.Context): JSONObject {
        val status = StatusClient(ctx)
        val srvStore = ServiceStore(ctx)
        val uiStore = UiStore(ctx)
        val vpsStore = KiwiVmConfigStore(ctx)
        val vpsAccounts = vpsStore.loadAccounts()
        val vpsSelected = vpsStore.resolveSelectedAccount(vpsAccounts)
        val vpsCached = vpsSelected?.let { vpsStore.loadSnapshot(it.id) }
        val currentProfile = status.currentProfile()

        return JSONObject().apply {
            put("ok", true)
            put("package", ctx.packageName)
            put("running", currentProfile != null)
            put("current_profile", currentProfile ?: JSONObject.NULL)
            put("has_active_profile", status.hasActiveProfile())
            put("today_proxy_bytes", status.todayProxyTotal())
            put("selected_node", WidgetRenderer.resolveNodeLabel(ctx))
            put("super_island_traffic", srvStore.superIslandTraffic)
            put("super_island_mode", srvStore.superIslandDisplayMode.name)
            put("widget_refresh_interval_sec", srvStore.widgetRefreshIntervalSec)
            put("floating_traffic_window", srvStore.floatingTrafficWindow)
            put("lan_traffic_dashboard", srvStore.lanTrafficDashboard)
            put("lan_dashboard_port", LanDashboardModule.DEFAULT_PORT)
            put("dynamic_notification", srvStore.dynamicNotification)
            put("dark_mode", uiStore.darkMode.name)
            put("enable_vpn", uiStore.enableVpn)
            put("vps_configured_count", vpsAccounts.size)
            put("vps_has_cached_snapshot", vpsCached != null)
            put("has_vps_widget", VpsWidgetRenderer.hasAnyWidget(ctx))
        }
    }

    private fun applyPref(ctx: android.content.Context, arg: String?): JSONObject {
        if (arg.isNullOrBlank() || "=" !in arg) {
            return JSONObject().put("ok", false).put("error", "Expected --arg key=value")
        }
        val (key, value) = arg.split("=", limit = 2).map { it.trim() }
        val srvStore = ServiceStore(ctx)
        val uiStore = UiStore(ctx)

        return runCatching {
            when (key) {
                "super_island_mode" -> {
                    srvStore.superIslandDisplayMode = SuperIslandDisplayMode.valueOf(value)
                    ctx.sendSuperIslandChanged()
                }
                "super_island_traffic" -> {
                    srvStore.superIslandTraffic = value.toBooleanStrict()
                    ctx.sendSuperIslandChanged()
                }
                "widget_refresh_interval_sec" -> {
                    srvStore.widgetRefreshIntervalSec = value.toInt().coerceIn(1, 30)
                    ctx.sendWidgetSettingsChanged()
                }
                "lan_traffic_dashboard" -> {
                    srvStore.lanTrafficDashboard = value.toBooleanStrict()
                    ctx.sendLanDashboardChanged()
                }
                "dark_mode" -> {
                    uiStore.darkMode = DarkMode.valueOf(value)
                }
                else -> error("Unsupported pref key: $key")
            }
            JSONObject().apply {
                put("ok", true)
                put("key", key)
                put("value", value)
            }
        }.getOrElse { exc ->
            JSONObject().apply {
                put("ok", false)
                put("error", exc.message ?: exc.toString())
            }
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
