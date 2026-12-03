package com.github.kr328.clash

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.widget.WidgetRenderer
import com.github.kr328.clash.util.startClashService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class WidgetToggleActivity : ComponentActivity() {
    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val second = startClashService()
            if (second != null) {
                Toast.makeText(this, DesignR.string.unable_to_start_vpn, Toast.LENGTH_LONG).show()
                restoreStoppedWidget()
            }
        } else {
            restoreStoppedWidget()
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)

        val startResult = runCatching { startClashService() }
        if (startResult.isFailure) {
            Toast.makeText(this, DesignR.string.unable_to_start_vpn, Toast.LENGTH_LONG).show()
            restoreStoppedWidget()
            finish()
            return
        }
        val vpnRequest = startResult.getOrNull()
        if (vpnRequest == null) {
            finish()
            return
        }

        runCatching {
            vpnLauncher.launch(vpnRequest)
        }.onFailure {
            Toast.makeText(this, DesignR.string.unable_to_start_vpn, Toast.LENGTH_LONG).show()
            restoreStoppedWidget()
            finish()
        }
    }

    private fun restoreStoppedWidget() {
        val appCtx = applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val todayProxy = StatusClient(appCtx).todayProxyTotal()
            WidgetRenderer.updateAllWidgets(
                appCtx,
                WidgetRenderer.Snapshot(
                    mode = WidgetRenderer.Mode.Stopped,
                    nodeLabel = WidgetRenderer.resolveNodeLabel(appCtx),
                    todayProxyTotal = todayProxy,
                ),
            )
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
