package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.service.model.TrafficSessionRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TrafficSessionAdapter(
    private val context: Context,
    private val onClicked: (TrafficSessionRecord) -> Unit,
) : RecyclerView.Adapter<TrafficSessionAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val timeRangeView: TextView = view.findViewById(R.id.time_range_view)
        val statusBadgeView: TextView = view.findViewById(R.id.status_badge_view)
        val profileView: TextView = view.findViewById(R.id.profile_view)
        val proxyTotalView: TextView = view.findViewById(R.id.proxy_total_view)
        val proxyDetailView: TextView = view.findViewById(R.id.proxy_detail_view)
        val directTotalView: TextView = view.findViewById(R.id.direct_total_view)
        val directDetailView: TextView = view.findViewById(R.id.direct_detail_view)
        val ratioProgressView: ProgressBar = view.findViewById(R.id.ratio_progress_view)
        val summaryView: TextView = view.findViewById(R.id.summary_view)
    }

    private var items: List<TrafficSessionRecord> = emptyList()
    private val dateTimeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    private val timeOnlyFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dayKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private val primaryColor = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
    private val normalTextColor = context.resolveThemedColor(android.R.attr.textColorSecondary)

    fun update(newItems: List<TrafficSessionRecord>) {
        items = newItems
        notifyDataSetChanged()
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = context.layoutInflater.inflate(R.layout.adapter_traffic_session, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val startDate = Date(item.startedAt)
        val endMillis = if (item.active) System.currentTimeMillis() else item.endedAt.coerceAtLeast(item.startedAt)
        val endDate = Date(endMillis)

        val startStr = dateTimeFormat.format(startDate)
        val endStr = if (item.active) {
            context.getString(R.string.traffic_session_running)
        } else if (dayKeyFormat.format(startDate) == dayKeyFormat.format(endDate)) {
            timeOnlyFormat.format(endDate)
        } else {
            dateTimeFormat.format(endDate)
        }

        holder.timeRangeView.text = "$startStr  ~  $endStr"
        if (item.active) {
            holder.statusBadgeView.text = context.getString(R.string.traffic_session_running)
            holder.statusBadgeView.setTextColor(primaryColor)
        } else {
            holder.statusBadgeView.text = formatDuration(endMillis - item.startedAt)
            holder.statusBadgeView.setTextColor(normalTextColor)
        }

        holder.profileView.text = item.profileName.ifBlank { "Default" }

        holder.proxyTotalView.text = formatTrafficBytes(item.proxyTotal)
        holder.proxyDetailView.text = context.getString(
            R.string.format_traffic_up_down,
            formatTrafficBytes(item.proxyUpload),
            formatTrafficBytes(item.proxyDownload),
        )

        holder.directTotalView.text = formatTrafficBytes(item.directTotal)
        holder.directDetailView.text = context.getString(
            R.string.format_traffic_up_down,
            formatTrafficBytes(item.directUpload),
            formatTrafficBytes(item.directDownload),
        )

        val grand = item.grandTotal
        val proxyRatio = if (grand > 0L) item.proxyTotal.toDouble() / grand.toDouble() else 0.0
        holder.ratioProgressView.progress = (proxyRatio * 1000.0).toInt().coerceIn(0, 1000)
        holder.summaryView.text = context.getString(
            R.string.format_traffic_session_total,
            formatTrafficBytes(grand),
            (proxyRatio * 100.0).toInt(),
        )
        holder.itemView.setOnClickListener {
            onClicked(item)
        }
    }

    override fun getItemCount(): Int = items.size
}
