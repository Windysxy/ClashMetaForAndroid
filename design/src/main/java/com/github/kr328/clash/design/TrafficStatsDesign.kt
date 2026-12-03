package com.github.kr328.clash.design

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.TextView
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.adapter.TrafficAppAdapter
import com.github.kr328.clash.design.adapter.TrafficSessionAdapter
import com.github.kr328.clash.design.databinding.DesignTrafficStatsBinding
import com.github.kr328.clash.design.dialog.AppBottomSheetDialog
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.isTelevision
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.model.AppProxyTrafficRecord
import com.github.kr328.clash.service.model.TrafficSessionRecord
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
        data class OpenSessionDetail(val session: TrafficSessionRecord) : Request()
        object ToggleFloatingWindow : Request()
        object Refresh : Request()
        object Clear : Request()
    }

    class SessionDetailHandle internal constructor(
        val sessionId: Long,
        private val dialog: AppBottomSheetDialog,
        private val updateFn: (TrafficSessionRecord, List<AppProxyTrafficRecord>) -> Unit,
    ) {
        val isShowing: Boolean
            get() = dialog.isShowing

        fun update(session: TrafficSessionRecord, appItems: List<AppProxyTrafficRecord>) {
            if (dialog.isShowing) {
                updateFn(session, appItems)
            }
        }

        fun dismiss() {
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        }
    }

    private val binding = DesignTrafficStatsBinding
        .inflate(context.layoutInflater, context.root, false)

    private val appAdapter = TrafficAppAdapter(context)
    private val sessionAdapter = TrafficSessionAdapter(context) { session ->
        requests.trySend(Request.OpenSessionDetail(session))
    }

    private var currentTab: Tab = Tab.Apps

    override val root: View
        get() = binding.root

    init {
        binding.self = this
        binding.showAppTab = true
        binding.showFloatingToggle = !context.isTelevision()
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

    suspend fun selectTab(tab: Tab) {
        withContext(Dispatchers.Main) {
            val targetIdx = if (tab == Tab.Apps) 0 else 1
            if (binding.tabLayout.selectedTabPosition != targetIdx) {
                binding.tabLayout.getTabAt(targetIdx)?.select()
            }
        }
    }

    suspend fun setFloatingWindowEnabled(enabled: Boolean) {
        withContext(Dispatchers.Main) {
            val tint = if (enabled) {
                context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
            } else {
                context.resolveThemedColor(androidx.appcompat.R.attr.colorControlNormal)
            }
            ImageViewCompat.setImageTintList(binding.floatingView, ColorStateList.valueOf(tint))
        }
    }

    suspend fun showSessionDetail(
        session: TrafficSessionRecord,
        appItems: List<AppProxyTrafficRecord>,
    ): SessionDetailHandle = withContext(Dispatchers.Main) {
        val view = context.layoutInflater.inflate(R.layout.dialog_traffic_session_detail, null, false)
        val dialog = AppBottomSheetDialog(context)
        dialog.setContentView(view)

        val dateTimeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val timeOnlyFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
        val dayKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        val timeView = view.findViewById<TextView>(R.id.detail_time_view)
        val profileView = view.findViewById<TextView>(R.id.detail_profile_view)
        val summaryView = view.findViewById<TextView>(R.id.detail_summary_view)
        val listView = view.findViewById<RecyclerView>(R.id.detail_app_list)
        val emptyView = view.findViewById<TextView>(R.id.detail_empty_view)

        val detailAdapter = TrafficAppAdapter(context)
        listView.layoutManager = LinearLayoutManager(context)
        listView.adapter = detailAdapter

        fun bindContent(s: TrafficSessionRecord, items: List<AppProxyTrafficRecord>) {
            val startDate = Date(s.startedAt)
            val endMillis = if (s.active) System.currentTimeMillis() else s.endedAt.coerceAtLeast(s.startedAt)
            val endDate = Date(endMillis)
            val startStr = dateTimeFormat.format(startDate)
            val endStr = if (s.active) {
                context.getString(R.string.traffic_session_running)
            } else if (dayKeyFormat.format(startDate) == dayKeyFormat.format(endDate)) {
                timeOnlyFormat.format(endDate)
            } else {
                dateTimeFormat.format(endDate)
            }

            timeView.text = "$startStr  ~  $endStr"
            profileView.text = s.profileName.ifBlank { "Default" }
            summaryView.text = context.getString(
                R.string.format_traffic_session_header_summary,
                formatTrafficBytes(s.proxyTotal),
                formatTrafficBytes(s.proxyUpload),
                formatTrafficBytes(s.proxyDownload),
                formatTrafficBytes(s.directTotal),
            )

            if (items.isEmpty()) {
                listView.visibility = View.GONE
                emptyView.visibility = View.VISIBLE
            } else {
                emptyView.visibility = View.GONE
                listView.visibility = View.VISIBLE
                detailAdapter.update(items)
            }
        }

        bindContent(session, appItems)

        view.findViewById<View>(R.id.detail_close_view).setOnClickListener {
            dialog.dismiss()
        }

        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()

        SessionDetailHandle(session.id, dialog) { updatedSession, updatedItems ->
            bindContent(updatedSession, updatedItems)
        }
    }

    fun requestToggleFloatingWindow() {
        requests.trySend(Request.ToggleFloatingWindow)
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
