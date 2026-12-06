package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.model.Behavior
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.isTelevision
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.clash.module.LanDashboardModule
import com.github.kr328.clash.service.model.SuperIslandDisplayMode
import com.github.kr328.clash.service.store.ServiceStore

class AppSettingsDesign(
    context: Context,
    uiStore: UiStore,
    srvStore: ServiceStore,
    behavior: Behavior,
    running: Boolean,
    onHideIconChange: (hide: Boolean) -> Unit,
) : Design<AppSettingsDesign.Request>(context) {
    enum class Request {
        ReCreateAllActivities,
        ToggleFloatingWindow,
        ToggleSuperIsland,
        ToggleLanDashboard,
        SuperIslandModeChanged,
        WidgetSettingsChanged,
        PinTrafficCardWidget,
        PinCompactWidget,
        PinMiniWidget,
        PinVpsWidget,
    }

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val isTv = context.isTelevision()

        val screen = preferenceScreen(context) {
            category(R.string.behavior)

            switch(
                value = behavior::autoRestart,
                icon = R.drawable.ic_baseline_restore,
                title = R.string.auto_restart,
                summary = R.string.allow_clash_auto_restart,
            )

            category(R.string.interface_)

            selectableList(
                value = uiStore::darkMode,
                values = DarkMode.values(),
                valuesText = arrayOf(
                    R.string.follow_system_android_10,
                    R.string.always_light,
                    R.string.always_dark
                ),
                icon = R.drawable.ic_baseline_brightness_4,
                title = R.string.dark_mode
            ) {
                listener = OnChangedListener {
                    requests.trySend(Request.ReCreateAllActivities)
                }
            }

            if (!isTv) {
                switch(
                    value = uiStore::hideAppIcon,
                    icon = R.drawable.ic_baseline_hide,
                    title = R.string.hide_app_icon_title,
                    summary = R.string.hide_app_icon_desc,
                ) {
                    listener = OnChangedListener {
                        onHideIconChange(uiStore::hideAppIcon.get())
                    }
                }

                switch(
                    value = uiStore::hideFromRecents,
                    icon = R.drawable.ic_baseline_stack,
                    title = R.string.hide_from_recents_title,
                    summary = R.string.hide_from_recents_desc,
                ) {
                    listener = OnChangedListener {
                        requests.trySend(Request.ReCreateAllActivities)
                    }
                }
            }

            category(R.string.service)

            switch(
                value = srvStore::dynamicNotification,
                icon = R.drawable.ic_baseline_domain,
                title = R.string.show_traffic,
                summary = R.string.show_traffic_summary
            ) {
                enabled = !running
            }

            switch(
                value = srvStore::lanTrafficDashboard,
                icon = R.drawable.ic_baseline_view_list,
                title = R.string.lan_dashboard_title,
                summary = R.string.lan_dashboard_desc,
            ) {
                val updateSummary = {
                    val url = LanDashboardModule.buildDashboardUrl()
                    summary = if (srvStore.lanTrafficDashboard && url != null) {
                        context.getString(R.string.format_lan_dashboard_running_url, url)
                    } else {
                        context.getString(R.string.lan_dashboard_desc)
                    }
                }
                updateSummary()
                listener = OnChangedListener {
                    updateSummary()
                    requests.trySend(Request.ToggleLanDashboard)
                }
            }

            if (!isTv) {
                switch(
                    value = srvStore::floatingTrafficWindow,
                    icon = R.drawable.ic_baseline_picture_in_picture,
                    title = R.string.floating_traffic_window_title,
                    summary = R.string.floating_traffic_window_desc,
                ) {
                    listener = OnChangedListener {
                        requests.trySend(Request.ToggleFloatingWindow)
                    }
                }

                switch(
                    value = srvStore::superIslandTraffic,
                    icon = R.drawable.ic_baseline_flash_on,
                    title = R.string.super_island_traffic_title,
                    summary = R.string.super_island_traffic_desc,
                ) {
                    listener = OnChangedListener {
                        requests.trySend(Request.ToggleSuperIsland)
                    }
                }

                selectableList(
                    value = srvStore::superIslandDisplayMode,
                    values = SuperIslandDisplayMode.values(),
                    valuesText = arrayOf(
                        R.string.super_island_mode_icon_only,
                        R.string.super_island_mode_proxy_traffic,
                    ),
                    icon = R.drawable.ic_baseline_view_list,
                    title = R.string.super_island_display_mode_title,
                ) {
                    listener = OnChangedListener {
                        requests.trySend(Request.SuperIslandModeChanged)
                    }
                }

                selectableList(
                    value = srvStore::widgetRefreshIntervalSec,
                    values = arrayOf(1, 2, 3, 5, 10),
                    valuesText = arrayOf(
                        R.string.widget_interval_1s,
                        R.string.widget_interval_2s,
                        R.string.widget_interval_3s,
                        R.string.widget_interval_5s,
                        R.string.widget_interval_10s,
                    ),
                    icon = R.drawable.ic_baseline_update,
                    title = R.string.widget_refresh_interval_title,
                ) {
                    listener = OnChangedListener {
                        requests.trySend(Request.WidgetSettingsChanged)
                    }
                }

                clickable(
                    title = R.string.widget_add_card_title,
                    icon = R.drawable.ic_baseline_add,
                    summary = R.string.widget_add_card_desc,
                ) {
                    clicked {
                        requests.trySend(Request.PinTrafficCardWidget)
                    }
                }

                clickable(
                    title = R.string.widget_add_compact_title,
                    icon = R.drawable.ic_baseline_add,
                    summary = R.string.widget_add_compact_desc,
                ) {
                    clicked {
                        requests.trySend(Request.PinCompactWidget)
                    }
                }

                clickable(
                    title = R.string.widget_add_mini_title,
                    icon = R.drawable.ic_baseline_add,
                    summary = R.string.widget_add_mini_desc,
                ) {
                    clicked {
                        requests.trySend(Request.PinMiniWidget)
                    }
                }

                clickable(
                    title = R.string.widget_add_vps_title,
                    icon = R.drawable.ic_baseline_cloud,
                    summary = R.string.widget_add_vps_desc,
                ) {
                    clicked {
                        requests.trySend(Request.PinVpsWidget)
                    }
                }
            }
        }

        binding.content.addView(screen.root)
    }
}