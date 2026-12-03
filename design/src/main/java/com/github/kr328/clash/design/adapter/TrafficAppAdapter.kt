package com.github.kr328.clash.design.adapter

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.service.model.AppProxyTrafficRecord
import com.github.kr328.clash.service.model.TrafficAppKeys
import java.util.Locale

class TrafficAppAdapter(
    private val context: Context,
    private val onClicked: ((AppProxyTrafficRecord) -> Unit)? = null,
) : RecyclerView.Adapter<TrafficAppAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val iconView: ImageView = view.findViewById(R.id.icon_view)
        val titleView: TextView = view.findViewById(R.id.title_view)
        val totalView: TextView = view.findViewById(R.id.total_view)
        val subtitleView: TextView = view.findViewById(R.id.subtitle_view)
        val progressView: ProgressBar = view.findViewById(R.id.progress_view)
        val detailView: TextView = view.findViewById(R.id.detail_view)
        val percentView: TextView = view.findViewById(R.id.percent_view)
    }

    private var items: List<AppProxyTrafficRecord> = emptyList()
    private var grandTotal: Long = 0L
    private val iconCache = HashMap<String, Drawable?>()

    fun update(newItems: List<AppProxyTrafficRecord>) {
        items = newItems
        grandTotal = newItems.sumOf { it.total }
        notifyDataSetChanged()
    }

    private fun loadIcon(appKey: String): Drawable? {
        return iconCache.getOrPut(appKey) {
            when (appKey) {
                TrafficAppKeys.SYSTEM -> ContextCompat.getDrawable(context, R.drawable.ic_baseline_settings)
                TrafficAppKeys.UNKNOWN -> ContextCompat.getDrawable(context, R.drawable.ic_baseline_vpn_lock)
                else -> runCatching {
                    context.packageManager.getApplicationIcon(appKey)
                }.getOrElse {
                    ContextCompat.getDrawable(context, R.drawable.ic_baseline_apps)
                }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = context.layoutInflater.inflate(R.layout.adapter_traffic_app, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]

        holder.iconView.setImageDrawable(loadIcon(item.appKey))

        when (item.appKey) {
            TrafficAppKeys.SYSTEM -> {
                holder.titleView.text = context.getString(R.string.traffic_app_system_label)
                holder.subtitleView.text = context.getString(R.string.traffic_app_system_desc)
            }
            TrafficAppKeys.UNKNOWN -> {
                holder.titleView.text = context.getString(R.string.traffic_app_unknown_label)
                holder.subtitleView.text = context.getString(R.string.traffic_app_unknown_desc)
            }
            else -> {
                holder.titleView.text = item.appLabel.ifBlank { item.appKey }
                holder.subtitleView.text = item.appKey
            }
        }

        holder.totalView.text = formatTrafficBytes(item.total)
        holder.detailView.text = context.getString(
            R.string.format_traffic_up_down,
            formatTrafficBytes(item.upload),
            formatTrafficBytes(item.download),
        )

        val ratio = if (grandTotal > 0L) item.total.toDouble() / grandTotal.toDouble() else 0.0
        holder.progressView.progress = (ratio * 1000.0).toInt().coerceIn(0, 1000)
        holder.percentView.text = String.format(Locale.US, "%.1f%%", ratio * 100.0)

        holder.itemView.setOnClickListener {
            onClicked?.invoke(item)
        }
    }

    override fun getItemCount(): Int = items.size
}
