package com.github.kr328.clash.common.constants

import android.content.ComponentName
import com.github.kr328.clash.common.util.packageName

object Components {
    private const val componentsPackageName = "com.github.kr328.clash"

    val MAIN_ACTIVITY = ComponentName(packageName, "$componentsPackageName.MainActivity")
    val PROPERTIES_ACTIVITY = ComponentName(packageName, "$componentsPackageName.PropertiesActivity")
    val TRAFFIC_STATS_ACTIVITY = ComponentName(packageName, "$componentsPackageName.TrafficStatsActivity")
    val VPS_STATUS_ACTIVITY = ComponentName(packageName, "$componentsPackageName.VpsStatusActivity")
    val WIDGET_TOGGLE_ACTIVITY = ComponentName(packageName, "$componentsPackageName.WidgetToggleActivity")
    val TRAFFIC_WIDGET_PROVIDER = ComponentName(packageName, "$componentsPackageName.widget.ClashTrafficWidgetProvider")
    val COMPACT_WIDGET_PROVIDER = ComponentName(packageName, "$componentsPackageName.widget.ClashCompactWidgetProvider")
    val MINI_WIDGET_PROVIDER = ComponentName(packageName, "$componentsPackageName.widget.ClashMiniWidgetProvider")
    val VPS_WIDGET_PROVIDER = ComponentName(packageName, "$componentsPackageName.widget.ClashVpsWidgetProvider")
}