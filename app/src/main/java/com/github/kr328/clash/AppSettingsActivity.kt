package com.github.kr328.clash

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.common.util.componentName
import com.github.kr328.clash.design.AppSettingsDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.model.Behavior
import com.github.kr328.clash.design.store.UiStore.Companion.mainActivityAlias
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.clash.module.SuperIslandHelper
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.sendFloatingWindowChanged
import com.github.kr328.clash.service.util.sendSuperIslandChanged
import com.github.kr328.clash.service.util.sendWidgetSettingsChanged
import com.github.kr328.clash.util.ApplicationObserver
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

class AppSettingsActivity : BaseActivity<AppSettingsDesign>(), Behavior {
    override suspend fun main() {
        val srvStore = ServiceStore(this)
        if (srvStore.floatingTrafficWindow && !hasOverlayPermission()) {
            srvStore.floatingTrafficWindow = false
        }

        val design = AppSettingsDesign(
            this,
            uiStore,
            srvStore,
            this,
            clashRunning,
            ::onHideIconChange,
        )

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ClashStart, Event.ClashStop, Event.ServiceRecreated ->
                            recreate()
                        else -> Unit
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        AppSettingsDesign.Request.ReCreateAllActivities -> {
                            ApplicationObserver.createdActivities.forEach {
                                it.recreate()
                            }
                        }
                        AppSettingsDesign.Request.ToggleFloatingWindow -> {
                            if (srvStore.floatingTrafficWindow && !hasOverlayPermission()) {
                                srvStore.floatingTrafficWindow = false
                                design.showToast(
                                    DesignR.string.floating_traffic_permission_required,
                                    ToastDuration.Long,
                                )
                                requestOverlayPermission()
                                if (hasOverlayPermission()) {
                                    srvStore.floatingTrafficWindow = true
                                    sendFloatingWindowChanged()
                                    design.showToast(
                                        DesignR.string.floating_traffic_enabled,
                                        ToastDuration.Short,
                                    )
                                }
                                recreate()
                            } else {
                                sendFloatingWindowChanged()
                                design.showToast(
                                    if (srvStore.floatingTrafficWindow)
                                        DesignR.string.floating_traffic_enabled
                                    else
                                        DesignR.string.floating_traffic_disabled,
                                    ToastDuration.Short,
                                )
                            }
                        }
                        AppSettingsDesign.Request.ToggleSuperIsland -> {
                            sendSuperIslandChanged()
                            if (srvStore.superIslandTraffic) {
                                val promotedOk = SuperIslandHelper.canPostPromotedNotifications(this@AppSettingsActivity)
                                val focusOk = SuperIslandHelper.canShowXiaomiFocus(this@AppSettingsActivity)
                                if (Build.VERSION.SDK_INT >= 36 && !promotedOk && !focusOk) {
                                    design.showToast(
                                        DesignR.string.super_island_permission_tip,
                                        ToastDuration.Long,
                                    )
                                    runCatching {
                                        startActivityForResult(
                                            ActivityResultContracts.StartActivityForResult(),
                                            SuperIslandHelper.createPromotionSettingsIntent(this@AppSettingsActivity),
                                        )
                                    }
                                    sendSuperIslandChanged()
                                } else {
                                    design.showToast(
                                        DesignR.string.super_island_enabled,
                                        ToastDuration.Short,
                                    )
                                }
                            } else {
                                design.showToast(
                                    DesignR.string.super_island_disabled,
                                    ToastDuration.Short,
                                )
                            }
                        }
                        AppSettingsDesign.Request.WidgetSettingsChanged -> {
                            sendWidgetSettingsChanged()
                        }
                    }
                }
            }
        }
    }

    private fun hasOverlayPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
    }

    private suspend fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching {
            startActivityForResult(ActivityResultContracts.StartActivityForResult(), intent)
        }
    }

    override var autoRestart: Boolean
        get() {
            val status = packageManager.getComponentEnabledSetting(
                RestartReceiver::class.componentName
            )

            return status == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        set(value) {
            val status = if (value)
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED

            packageManager.setComponentEnabledSetting(
                RestartReceiver::class.componentName,
                status,
                PackageManager.DONT_KILL_APP,
            )
        }

    private fun onHideIconChange(hide: Boolean) {
        val newState = if (hide) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        packageManager.setComponentEnabledSetting(
            mainActivityAlias,
            newState,
            PackageManager.DONT_KILL_APP
        )
    }
}
