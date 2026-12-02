package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.adapter.TrafficAppAdapter
import com.github.kr328.clash.design.adapter.TrafficSessionAdapter
import com.github.kr328.clash.design.databinding.DesignTrafficStatsBinding
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.model.AppProxyTrafficRecord
import com.github.kr328.clash.service.model.TrafficSessionRecord
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class TrafficStatsDesign(context: Context) : Design<TrafficStatsDesign.Request>(context) {
    enum class Tab {
        Apps,
        Sessions,
    }

    enum class Period {
        Day,
        Month,
        Year,
    }

    sealed class Request {
        data class SelectTab(val tab: Tab) : Request()
        data class SelectPeriod(val period: Period) : Request()
        data class ShiftPeriod(val delta: Int) : Request()
        object Refresh : Request()
        object Clear : Request()
    }

    private val binding = DesignTrafficStatsBinding
        .inflate(context.layoutInflater, context.root, false)

    private val appAdapter = TrafficAppAdapter(context)
    private val sessionAdapter = TrafficSessionAdapter(context)

    private var currentTab: Tab = Tab.Apps

    override val root: View
        get() = binding.root

    init {
        binding.self = this
        binding.showAppTab = true
        binding.empty = true
        binding.emptyMessage = context.getString(R.string.traffic_empty_apps)
        binding.canGoNext = false
        binding.summaryTotal = formatTrafficBytes(0L)
        binding.summaryDetail = context.getString(
            R.string.format_traffic_summary_detail,
            formatTrafficBytes(0L),
            formatTrafficBytes(0L),
            0,
        )

        binding.activityBarLayout.applyFrom(context)

        binding.recyclerList.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = appAdapter
            bindAppBarElevation(binding.activityBarLayout)
        }

        binding.tabLayout.addTab(
            binding.tabLayout.newTab().setText(R.string.traffic_stats_tab_apps)
        )
        binding.tabLayout.addTab(
            binding.tabLayout.newTab().setText(R.string.traffic_stats_tab_sessions)
        )
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val target = if (tab.position == 0) Tab.Apps else Tab.Sessions
                if (target != currentTab) {
                    currentTab = target
                    binding.showAppTab = target == Tab.Apps
                    binding.recyclerList.adapter =
                        if (target == Tab.Apps) appAdapter else sessionAdapter
                    requests.trySend(Request.SelectTab(target))
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        binding.periodToggleGroup.check(R.id.btn_period_day)
        binding.periodToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val period = when (checkedId) {
                R.id.btn_period_month -> Period.Month
                R.id.btn_period_year -> Period.Year
                else -> Period.Day
            }
            requests.trySend(Request.SelectPeriod(period))
        }
    }

    suspend fun patchAppTraffic(
        periodLabel: String,
        canGoNext: Boolean,
        items: List<AppProxyTrafficRecord>,
    ) {
        withContext(Dispatchers.Main) {
            binding.periodLabel = periodLabel
            binding.canGoNext = canGoNext

            val totalUpload = items.sumOf { it.upload }
            val totalDownload = items.sumOf { it.download }
            binding.summaryTotal = formatTrafficBytes(totalUpload + totalDownload)
            binding.summaryDetail = context.getString(
                R.string.format_traffic_summary_detail,
                formatTrafficBytes(totalUpload),
                formatTrafficBytes(totalDownload),
                items.size,
            )

            appAdapter.update(items)

            if (currentTab == Tab.Apps) {
                binding.empty = items.isEmpty()
                binding.emptyMessage = context.getString(R.string.traffic_empty_apps)
            }
        }
    }

    suspend fun patchSessions(items: List<TrafficSessionRecord>) {
        withContext(Dispatchers.Main) {
            sessionAdapter.update(items)
            if (currentTab == Tab.Sessions) {
                binding.empty = items.isEmpty()
                binding.emptyMessage = context.getString(R.string.traffic_empty_sessions)
            }
        }
    }

    suspend fun confirmClear(): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.traffic_clear_confirm_title)
                .setMessage(R.string.traffic_clear_confirm_message)
                .setNegativeButton(R.string.cancel) { _, _ ->
                    if (cont.isActive) cont.resume(false)
                }
                .setPositiveButton(R.string.ok) { _, _ ->
                    if (cont.isActive) cont.resume(true)
                }
                .setOnCancelListener {
                    if (cont.isActive) cont.resume(false)
                }
                .show()

            cont.invokeOnCancellation { dialog.dismiss() }
        }
    }

    fun requestShiftPeriod(delta: Int) {
        requests.trySend(Request.ShiftPeriod(delta))
    }

    fun requestRefresh() {
        requests.trySend(Request.Refresh)
    }

    fun requestClear() {
        requests.trySend(Request.Clear)
    }
}
