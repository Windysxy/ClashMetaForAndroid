package com.github.kr328.clash.service.store

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider
import com.github.kr328.clash.service.PreferenceProvider
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.model.SuperIslandDisplayMode
import java.util.*

class ServiceStore(context: Context) {
    private val store = Store(
        PreferenceProvider
            .createSharedPreferencesFromContext(context)
            .asStoreProvider()
    )

    var activeProfile: UUID? by store.typedString(
        key = "active_profile",
        from = { if (it.isBlank()) null else UUID.fromString(it) },
        to = { it?.toString() ?: "" }
    )

    var defaultProfileInitialized: Boolean by store.boolean(
        key = "default_profile_initialized",
        defaultValue = false
    )

    var bypassPrivateNetwork: Boolean by store.boolean(
        key = "bypass_private_network",
        defaultValue = true
    )

    var accessControlMode: AccessControlMode by store.enum(
        key = "access_control_mode",
        defaultValue = AccessControlMode.AcceptAll,
        values = AccessControlMode.values()
    )

    var accessControlPackages by store.stringSet(
        key = "access_control_packages",
        defaultValue = emptySet()
    )

    var dnsHijacking by store.boolean(
        key = "dns_hijacking",
        defaultValue = true
    )

    var systemProxy by store.boolean(
        key = "system_proxy",
        defaultValue = true
    )

    var allowBypass by store.boolean(
        key = "allow_bypass",
        defaultValue = true
    )

    var allowIpv6 by store.boolean(
        key = "allow_ipv6",
        defaultValue = false
    )

    var tunStackMode by store.string(
        key = "tun_stack_mode",
        defaultValue = "mips"
    )

    var dynamicNotification by store.boolean(
        key = "dynamic_notification",
        defaultValue = true
    )

    var floatingTrafficWindow by store.boolean(
        key = "floating_traffic_window",
        defaultValue = false
    )

    var floatingWindowX by store.int(
        key = "floating_window_x",
        defaultValue = -1
    )

    var floatingWindowY by store.int(
        key = "floating_window_y",
        defaultValue = -1
    )

    var superIslandTraffic by store.boolean(
        key = "super_island_traffic",
        defaultValue = false
    )

    var superIslandDisplayMode by store.enum(
        key = "super_island_display_mode",
        defaultValue = SuperIslandDisplayMode.IconOnly,
        values = SuperIslandDisplayMode.values()
    )

    var widgetRefreshIntervalSec by store.int(
        key = "widget_refresh_interval_sec",
        defaultValue = 2
    )

    private val defaultLanDashboard: Boolean = runCatching {
        val uiMode = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType
        uiMode == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }.getOrDefault(false)

    var lanTrafficDashboard by store.boolean(
        key = "lan_traffic_dashboard",
        defaultValue = defaultLanDashboard
    )
}