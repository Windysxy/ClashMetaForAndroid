package com.github.kr328.clash.design.adapter

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.core.util.formatTrafficBytes
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.DomainTrafficDisplayItem
import com.github.kr328.clash.design.util.layoutInflater
import java.util.Locale

class TrafficDomainAdapter(
    private val context: Context,
    private val onClicked: (DomainTrafficDisplayItem) -> Unit,
) : RecyclerView.Adapter<TrafficDomainAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val hostView: TextView = view.findViewById(R.id.domain_host_view)
        val subcountView: TextView = view.findViewById(R.id.domain_subcount_view)
        val totalView: TextView = view.findViewById(R.id.domain_total_view)
        val metaView: TextView = view.findViewById(R.id.domain_meta_view)
        val progressView: ProgressBar = view.findViewById(R.id.domain_progress_view)
        val detailView: TextView = view.findViewById(R.id.domain_detail_view)
        val percentView: TextView = view.findViewById(R.id.domain_percent_view)
    }

    private var items: List<DomainTrafficDisplayItem> = emptyList()
    private var grandTotal: Long = 0L

    fun update(newItems: List<DomainTrafficDisplayItem>) {
        items = newItems
        grandTotal = newItems.sumOf { it.total }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = context.layoutInflater.inflate(R.layout.adapter_traffic_domain, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]

        holder.hostView.text = item.displayHost
        if (item.subdomainCount > 1) {
            holder.subcountView.visibility = View.VISIBLE
            holder.subcountView.text = context.getString(
                R.string.format_traffic_domain_subdomains,
                item.subdomainCount,
            )
        } else {
            holder.subcountView.visibility = View.GONE
        }

        holder.totalView.text = formatTrafficBytes(item.total)

        val metaText = listOfNotNull(
            item.rule.takeIf { it.isNotBlank() },
            item.node.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (metaText.isNotEmpty()) {
            holder.metaView.visibility = View.VISIBLE
            holder.metaView.text = metaText
        } else {
            holder.metaView.visibility = View.GONE
        }

        holder.detailView.text = context.getString(
            R.string.format_traffic_up_down,
            formatTrafficBytes(item.upload),
            formatTrafficBytes(item.download),
        )

        val ratio = if (grandTotal > 0L) item.total.toDouble() / grandTotal.toDouble() else 0.0
        holder.progressView.progress = (ratio * 1000.0).toInt().coerceIn(0, 1000)
        holder.percentView.text = String.format(Locale.US, "%.1f%%", ratio * 100.0)

        holder.itemView.setOnClickListener { onClicked(item) }
    }

    override fun getItemCount(): Int = items.size
}
