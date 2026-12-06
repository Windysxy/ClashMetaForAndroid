package com.github.kr328.clash

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.VpsStatusDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.vps.KiwiVmClient
import com.github.kr328.clash.service.vps.KiwiVmConfigStore
import com.github.kr328.clash.service.vps.VpsAccountConfig
import com.github.kr328.clash.service.vps.VpsLanConfigServer
import com.github.kr328.clash.service.vps.VpsUsagePoint
import com.github.kr328.clash.service.widget.VpsWidgetRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

class VpsStatusActivity : BaseActivity<VpsStatusDesign>() {
    private val usageCache = HashMap<String, Pair<Long, List<VpsUsagePoint>>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isTaskRoot) {
                    startActivity(
                        MainActivity::class.intent.addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    )
                }
                finish()
            }
        })
    }

    override suspend fun main() {
        val store = KiwiVmConfigStore(this)
        val design = VpsStatusDesign(this)
        setContentDesign(design)

        var accounts = withContext(Dispatchers.IO) { store.loadAccounts() }
        var selected = store.resolveSelectedAccount(accounts)
        var refreshJob: Job? = null
        var lastManualRefreshMs = 0L

        suspend fun renderCached() {
            val acc = selected
            val snap = if (acc != null) {
                withContext(Dispatchers.IO) { store.loadSnapshot(acc.id) }
            } else {
                null
            }
            design.renderAccounts(accounts, acc, snap)
            val cachedUsage = acc?.let { usageCache[it.id]?.second } ?: emptyList()
            design.setUsageHistory(cachedUsage)
        }

        fun launchRefresh(force: Boolean) {
            val acc = selected ?: return
            val now = System.currentTimeMillis()
            if (force && now - lastManualRefreshMs < MANUAL_DEBOUNCE_MS) {
                return
            }
            if (force) lastManualRefreshMs = now

            refreshJob?.cancel()
            refreshJob = launch {
                val existingSnap = withContext(Dispatchers.IO) { store.loadSnapshot(acc.id) }
                val needStatus = force || existingSnap == null || (now - existingSnap.fetchedAtMs >= AUTO_REFRESH_TTL_MS)
                val cachedUsageEntry = usageCache[acc.id]
                val needUsage = force || cachedUsageEntry == null || (now - cachedUsageEntry.first >= USAGE_CACHE_TTL_MS)

                if (!needStatus && !needUsage) return@launch

                design.setError(null)
                if (needStatus) {
                    design.setLoading(true)
                }

                // Launch usage stats fetch concurrently if needed
                val usageJob = if (needUsage) {
                    launch {
                        design.setUsageLoading(true)
                        val usageRes = runCatching {
                            withContext(Dispatchers.IO) { KiwiVmClient.fetchRawUsageStats(acc) }
                        }
                        if (isActive && selected?.id == acc.id) {
                            usageRes.onSuccess { pts ->
                                usageCache[acc.id] = System.currentTimeMillis() to pts
                                design.setUsageHistory(pts)
                            }.onFailure {
                                design.setUsageLoading(false)
                            }
                        }
                    }
                } else {
                    null
                }

                if (needStatus) {
                    // If no cache yet, do a fast getServiceInfo first so bandwidth appears immediately
                    if (existingSnap == null) {
                        val fastRes = runCatching {
                            withContext(Dispatchers.IO) { KiwiVmClient.fetchServiceInfo(acc) }
                        }
                        fastRes.onSuccess { fastSnap ->
                            withContext(Dispatchers.IO) {
                                store.saveSnapshot(fastSnap)
                                VpsWidgetRenderer.updateAllWidgets(applicationContext)
                            }
                            if (isActive && selected?.id == acc.id) {
                                design.renderAccounts(accounts, acc, fastSnap)
                            }
                        }
                    }

                    // Fetch full live status (with fallback to basic getServiceInfo if live times out)
                    val liveRes = runCatching {
                        withContext(Dispatchers.IO) { KiwiVmClient.fetchLiveServiceInfo(acc) }
                    }.recoverCatching { liveErr ->
                        // Only fallback if we haven't already gotten a fresh fast snapshot just now
                        if (existingSnap != null) {
                            withContext(Dispatchers.IO) { KiwiVmClient.fetchServiceInfo(acc) }
                        } else {
                            throw liveErr
                        }
                    }

                    if (isActive && selected?.id == acc.id) {
                        liveRes.onSuccess { snap ->
                            withContext(Dispatchers.IO) {
                                store.saveSnapshot(snap)
                                VpsWidgetRenderer.updateAllWidgets(applicationContext)
                            }
                            design.renderAccounts(accounts, acc, snap)
                            design.setError(null)
                        }.onFailure { err ->
                            val msg = getString(
                                DesignR.string.format_vps_fetch_failed,
                                err.message ?: err.javaClass.simpleName,
                            )
                            design.setError(msg)
                        }
                        design.setLoading(false)
                    }
                }

                usageJob?.join()
            }
        }

        renderCached()
        if (selected != null) {
            launchRefresh(force = false)
        }

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it == Event.ActivityStart) {
                        accounts = withContext(Dispatchers.IO) { store.loadAccounts() }
                        selected = store.resolveSelectedAccount(accounts)
                        renderCached()
                        if (selected != null) {
                            launchRefresh(force = false)
                        }
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        VpsStatusDesign.Request.Refresh -> {
                            launchRefresh(force = true)
                        }
                        VpsStatusDesign.Request.AddAccount -> {
                            val form = design.showAccountEditorDialog(existing = null)
                            if (form != null) {
                                val saved = withContext(Dispatchers.IO) {
                                    store.upsertAccount(null, form.label, form.veid, form.apiKey)
                                }
                                accounts = withContext(Dispatchers.IO) { store.loadAccounts() }
                                selected = saved
                                design.showToast(DesignR.string.vps_saved, ToastDuration.Short)
                                renderCached()
                                launchRefresh(force = true)
                            }
                        }
                        VpsStatusDesign.Request.EditCurrent -> {
                            val current = selected ?: return@onReceive
                            val form = design.showAccountEditorDialog(existing = current)
                            if (form != null) {
                                val saved = withContext(Dispatchers.IO) {
                                    store.upsertAccount(current.id, form.label, form.veid, form.apiKey)
                                }
                                accounts = withContext(Dispatchers.IO) { store.loadAccounts() }
                                selected = saved
                                design.showToast(DesignR.string.vps_saved, ToastDuration.Short)
                                renderCached()
                                launchRefresh(force = true)
                            }
                        }
                        VpsStatusDesign.Request.DeleteCurrent -> {
                            val current = selected ?: return@onReceive
                            if (design.confirmDeleteAccount(current)) {
                                refreshJob?.cancel()
                                usageCache.remove(current.id)
                                withContext(Dispatchers.IO) {
                                    store.deleteAccount(current.id)
                                    VpsWidgetRenderer.updateAllWidgets(applicationContext)
                                }
                                accounts = withContext(Dispatchers.IO) { store.loadAccounts() }
                                selected = store.resolveSelectedAccount(accounts)
                                design.showToast(DesignR.string.vps_deleted, ToastDuration.Short)
                                renderCached()
                                if (selected != null) {
                                    launchRefresh(force = false)
                                }
                            }
                        }
                        VpsStatusDesign.Request.QrSetup -> {
                            val server = withContext(Dispatchers.IO) { VpsLanConfigServer.start() }
                            if (server == null) {
                                design.showToast(DesignR.string.nodes_lan_qr_no_network, ToastDuration.Long)
                            } else {
                                val payload = try {
                                    design.showLanQrConfigDialog(server.url, server.received)
                                } finally {
                                    withContext(Dispatchers.IO) { server.close() }
                                }
                                if (payload != null) {
                                    val saved = withContext(Dispatchers.IO) {
                                        store.upsertAccount(null, payload.label, payload.veid, payload.apiKey)
                                    }
                                    accounts = withContext(Dispatchers.IO) { store.loadAccounts() }
                                    selected = saved
                                    design.showToast(DesignR.string.vps_saved, ToastDuration.Short)
                                    renderCached()
                                    launchRefresh(force = true)
                                }
                            }
                        }
                        is VpsStatusDesign.Request.SelectAccount -> {
                            val next: VpsAccountConfig? = accounts.firstOrNull { it.id == req.accountId }
                            if (next != null && next.id != selected?.id) {
                                refreshJob?.cancel()
                                selected = next
                                withContext(Dispatchers.IO) {
                                    store.setSelectedAccountId(next.id)
                                    VpsWidgetRenderer.updateAllWidgets(applicationContext)
                                }
                                design.setError(null)
                                renderCached()
                                launchRefresh(force = false)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val AUTO_REFRESH_TTL_MS = 120_000L
        private const val USAGE_CACHE_TTL_MS = 600_000L
        private const val MANUAL_DEBOUNCE_MS = 5_000L
    }
}
