package com.github.kr328.clash.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.github.kr328.clash.AppSettingsActivity
import com.github.kr328.clash.HelpActivity
import com.github.kr328.clash.LogsActivity
import com.github.kr328.clash.MainActivity
import com.github.kr328.clash.MetaFeatureSettingsActivity
import com.github.kr328.clash.NetworkSettingsActivity
import com.github.kr328.clash.NodesActivity
import com.github.kr328.clash.OverrideSettingsActivity
import com.github.kr328.clash.ProfilesActivity
import com.github.kr328.clash.ProvidersActivity
import com.github.kr328.clash.ProxyActivity
import com.github.kr328.clash.SettingsActivity
import com.github.kr328.clash.TrafficStatsActivity
import com.github.kr328.clash.VpsStatusActivity
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log

class DebugRouterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)

        val uri = intent?.data
        val route = uri?.path?.trim('/') ?: ""
        val target: Intent? = when (route) {
            "", "main" -> Intent(this, MainActivity::class.java)
            "settings" -> Intent(this, SettingsActivity::class.java)
            "app_settings" -> Intent(this, AppSettingsActivity::class.java)
            "network_settings" -> Intent(this, NetworkSettingsActivity::class.java)
            "override_settings" -> Intent(this, OverrideSettingsActivity::class.java)
            "meta_settings" -> Intent(this, MetaFeatureSettingsActivity::class.java)
            "traffic_stats" -> Intent(this, TrafficStatsActivity::class.java).apply {
                if (uri?.getQueryParameter("open_current")?.equals("true", ignoreCase = true) == true) {
                    putExtra(Intents.EXTRA_OPEN_CURRENT_SESSION, true)
                }
            }
            "nodes" -> Intent(this, NodesActivity::class.java)
            "vps_status" -> Intent(this, VpsStatusActivity::class.java)
            "profiles" -> Intent(this, ProfilesActivity::class.java)
            "proxy" -> Intent(this, ProxyActivity::class.java)
            "providers" -> Intent(this, ProvidersActivity::class.java)
            "logs" -> Intent(this, LogsActivity::class.java)
            "help" -> Intent(this, HelpActivity::class.java)
            else -> null
        }

        if (target == null) {
            Log.w("DebugRouterActivity: unknown route '$route' (uri=$uri)")
            finish()
            return
        }

        target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(target)
        finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        val SUPPORTED_ROUTES = listOf(
            "app-debug://clash/main",
            "app-debug://clash/settings",
            "app-debug://clash/app_settings",
            "app-debug://clash/network_settings",
            "app-debug://clash/override_settings",
            "app-debug://clash/meta_settings",
            "app-debug://clash/traffic_stats?open_current=true",
            "app-debug://clash/vps_status",
            "app-debug://clash/nodes",
            "app-debug://clash/profiles",
            "app-debug://clash/proxy",
            "app-debug://clash/providers",
            "app-debug://clash/logs",
            "app-debug://clash/help",
        )
    }
}
