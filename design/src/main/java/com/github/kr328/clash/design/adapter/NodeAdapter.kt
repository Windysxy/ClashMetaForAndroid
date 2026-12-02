package com.github.kr328.clash.design.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.design.databinding.AdapterNodeBinding
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.service.model.ProxyNode

class NodeAdapter(
    private val context: Context,
    private val onClicked: (ProxyNode) -> Unit,
    private val onMenuClicked: (ProxyNode) -> Unit,
) : RecyclerView.Adapter<NodeAdapter.Holder>() {
    class Holder(val binding: AdapterNodeBinding) : RecyclerView.ViewHolder(binding.root)

    var nodes: List<ProxyNode> = emptyList()
        private set
    var selectedNodeId: String? = null
        private set

    @SuppressLint("NotifyDataSetChanged")
    fun update(newNodes: List<ProxyNode>, newSelectedNodeId: String?) {
        nodes = newNodes
        selectedNodeId = newSelectedNodeId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(
            AdapterNodeBinding.inflate(context.layoutInflater, parent, false)
        )
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val current = nodes[position]
        val binding = holder.binding

        binding.node = current
        binding.selected = (current.id == selectedNodeId)
        binding.setClicked { onClicked(current) }
        binding.setMenu { onMenuClicked(current) }
        binding.executePendingBindings()
    }

    override fun getItemCount(): Int = nodes.size
}
