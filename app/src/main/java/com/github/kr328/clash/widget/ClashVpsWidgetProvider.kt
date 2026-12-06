package com.github.kr328.clash.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.service.vps.KiwiVmClient
import com.github.kr328.clash.service.vps.KiwiVmConfigStore
import com.github.kr328.clash.service.widget.VpsWidgetRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ClashVpsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        scope.launch {
            try {
                handleRefresh(context.applicationContext, force = false)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val pending = goAsync()
        scope.launch {
            try {
                VpsWidgetRenderer.updateAllWidgets(context.applicationContext, refreshing = false)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        if (intent.action == Intents.ACTION_VPS_WIDGET_REFRESH) {
            val pending = goAsync()
            scope.launch {
                try {
                    handleRefresh(context.applicationContext, force = true)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun handleRefresh(context: Context, force: Boolean) {
        if (!VpsWidgetRenderer.hasAnyWidget(context)) return

        val store = KiwiVmConfigStore(context)
        val account = store.resolveSelectedAccount()
        if (account == null) {
            VpsWidgetRenderer.updateAllWidgets(context, refreshing = false)
            if (force) {
                runCatching {
                    val openIntent = Intent().apply {
                        component = Components.VPS_STATUS_ACTIVITY
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    context.startActivity(openIntent)
                }
            }
            return
        }

        val now = System.currentTimeMillis()
        val cached = store.loadSnapshot(account.id)
        if (force && now - lastManualRefreshMs < MANUAL_COOLDOWN_MS) {
            VpsWidgetRenderer.updateAllWidgets(context, refreshing = false)
            return
        }
        if (!force && cached != null && now - cached.fetchedAtMs < PERIODIC_TTL_MS) {
            VpsWidgetRenderer.updateAllWidgets(context, refreshing = false)
            return
        }

        if (force) lastManualRefreshMs = now
        VpsWidgetRenderer.updateAllWidgets(context, refreshing = true)

        val fetched = runCatching {
            KiwiVmClient.fetchLiveServiceInfo(account)
        }.recoverCatching {
            KiwiVmClient.fetchServiceInfo(account)
        }.getOrNull()

        if (fetched != null) {
            store.saveSnapshot(fetched)
        }
        VpsWidgetRenderer.updateAllWidgets(context, refreshing = false)
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val PERIODIC_TTL_MS = 15 * 60 * 1000L
        private const val MANUAL_COOLDOWN_MS = 5_000L

        @Volatile
        private var lastManualRefreshMs: Long = 0L
    }
}
