package com.github.kr328.clash

import com.github.kr328.clash.design.NodesDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.remote.FilesClient
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.model.ProxyNode
import com.github.kr328.clash.service.node.LanImportServer
import com.github.kr328.clash.service.node.NodeConfigManager
import com.github.kr328.clash.service.node.ProxyNodeUriParser
import com.github.kr328.clash.service.node.ProxySubscriptionFetcher
import com.github.kr328.clash.service.util.sendWidgetSettingsChanged
import com.github.kr328.clash.service.widget.WidgetRenderer
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.util.withProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.util.UUID

class NodesActivity : BaseActivity<NodesDesign>() {
    override suspend fun main() {
        val design = NodesDesign(this)

        setContentDesign(design)

        var nodes = loadNodes()
        var subscriptionUrls = loadSubscriptionUrls()
        var selectedNodeId = resolveSelectedId(nodes, loadSelectedNodeId())
        design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())

        suspend fun importRawText(raw: String) {
            val subUrls = ProxyNodeUriParser.extractSubscriptionUrls(raw)
            val directNodes = withContext(Dispatchers.Default) {
                ProxyNodeUriParser.parseBatch(raw)
            }

            var updatedNodes = nodes
            var updatedSubs = subscriptionUrls
            val previousSelectedName = nodes.firstOrNull { it.id == selectedNodeId }?.name

            if (subUrls.isNotEmpty()) {
                val fetchResult = runCatching {
                    design.withProgressDialog(getString(DesignR.string.nodes_fetching_subscription)) {
                        withContext(Dispatchers.IO) {
                            var accNodes = updatedNodes
                            val accSubs = updatedSubs.toMutableList()
                            for (url in subUrls) {
                                val fetched = ProxySubscriptionFetcher.fetchNodes(url)
                                accNodes = NodeConfigManager.mergeSubscriptionNodes(accNodes, url, fetched)
                                if (url !in accSubs) accSubs.add(url)
                            }
                            accNodes to accSubs.toList()
                        }
                    }
                }
                if (fetchResult.isFailure) {
                    val err = fetchResult.exceptionOrNull()
                    design.showErrorDialog(err?.message ?: err.toString())
                    return
                }
                val (n, s) = fetchResult.getOrThrow()
                updatedNodes = n
                updatedSubs = s
            }

            if (directNodes.isNotEmpty()) {
                updatedNodes = updatedNodes + directNodes
            }

            if (subUrls.isEmpty() && directNodes.isEmpty()) {
                design.showToast(DesignR.string.nodes_import_none, ToastDuration.Short)
                return
            }

            val preservedId = updatedNodes.firstOrNull { it.id == selectedNodeId }?.id
                ?: previousSelectedName?.let { prev -> updatedNodes.firstOrNull { it.name == prev }?.id }
                ?: updatedNodes.firstOrNull()?.id

            if (applyAndSave(design, updatedNodes, preservedId, updatedSubs)) {
                nodes = updatedNodes
                subscriptionUrls = updatedSubs
                selectedNodeId = resolveSelectedId(nodes, preservedId)
                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
            }
        }

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it == Event.ActivityStart) {
                        nodes = loadNodes()
                        subscriptionUrls = loadSubscriptionUrls()
                        selectedNodeId = resolveSelectedId(nodes, loadSelectedNodeId())
                        design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        is NodesDesign.Request.Select -> {
                            if (req.node.id == selectedNodeId) return@onReceive
                            val newSelectedId = req.node.id
                            if (applyAndSave(design, nodes, newSelectedId, subscriptionUrls, isSelectionOnly = true)) {
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                            }
                        }
                        NodesDesign.Request.Add -> {
                            val created = design.showNodeEditor(null) ?: return@onReceive
                            val updated = nodes + created
                            val newSelectedId = selectedNodeId ?: created.id
                            if (applyAndSave(design, updated, newSelectedId, subscriptionUrls)) {
                                nodes = updated
                                selectedNodeId = resolveSelectedId(nodes, newSelectedId)
                                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                            }
                        }
                        NodesDesign.Request.ImportUri -> {
                            val raw = design.showImportUriDialog() ?: return@onReceive
                            importRawText(raw)
                        }
                        NodesDesign.Request.ImportFromLanQr -> {
                            val server = withContext(Dispatchers.IO) { LanImportServer.start() }
                            if (server == null) {
                                design.showToast(DesignR.string.nodes_lan_qr_no_network, ToastDuration.Long)
                                return@onReceive
                            }
                            val raw = try {
                                design.showLanQrImportDialog(server.url, server.received)
                            } finally {
                                withContext(Dispatchers.IO) { server.close() }
                            }
                            if (!raw.isNullOrBlank()) {
                                importRawText(raw)
                            }
                        }
                        NodesDesign.Request.SyncSubscriptions -> {
                            if (subscriptionUrls.isEmpty()) return@onReceive
                            val previousSelectedName = nodes.firstOrNull { it.id == selectedNodeId }?.name

                            val syncResult = runCatching {
                                design.withProgressDialog(getString(DesignR.string.nodes_fetching_subscription)) {
                                    withContext(Dispatchers.IO) {
                                        var accNodes = nodes
                                        for (url in subscriptionUrls) {
                                            val fetched = ProxySubscriptionFetcher.fetchNodes(url)
                                            accNodes = NodeConfigManager.mergeSubscriptionNodes(accNodes, url, fetched)
                                        }
                                        accNodes
                                    }
                                }
                            }
                            if (syncResult.isFailure) {
                                val err = syncResult.exceptionOrNull()
                                design.showErrorDialog(err?.message ?: err.toString())
                                return@onReceive
                            }

                            val updatedNodes = syncResult.getOrThrow()
                            val preservedId = updatedNodes.firstOrNull { it.id == selectedNodeId }?.id
                                ?: previousSelectedName?.let { prev -> updatedNodes.firstOrNull { it.name == prev }?.id }
                                ?: updatedNodes.firstOrNull()?.id

                            if (applyAndSave(design, updatedNodes, preservedId, subscriptionUrls, isSync = true)) {
                                nodes = updatedNodes
                                selectedNodeId = resolveSelectedId(nodes, preservedId)
                                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                            }
                        }
                        is NodesDesign.Request.Edit -> {
                            val edited = design.showNodeEditor(req.node) ?: return@onReceive
                            val updated = nodes.map { if (it.id == req.node.id) edited else it }
                            val newSelectedId = resolveSelectedId(updated, selectedNodeId)
                            if (applyAndSave(design, updated, newSelectedId, subscriptionUrls)) {
                                nodes = updated
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                            }
                        }
                        is NodesDesign.Request.Duplicate -> {
                            val copy = req.node.copy(
                                id = UUID.randomUUID().toString(),
                                name = "${req.node.name} Copy",
                                sourceUrl = "",
                            )
                            val updated = nodes + copy
                            val newSelectedId = resolveSelectedId(updated, selectedNodeId)
                            if (applyAndSave(design, updated, newSelectedId, subscriptionUrls)) {
                                nodes = updated
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                            }
                        }
                        is NodesDesign.Request.Delete -> {
                            val updated = nodes.filterNot { it.id == req.node.id }
                            val remainingSources = updated.mapNotNull { it.sourceUrl.takeIf { u -> u.isNotBlank() } }.toSet()
                            val updatedSubs = subscriptionUrls.filter { it in remainingSources }
                            val newSelectedId = resolveSelectedId(updated, selectedNodeId)
                            if (applyAndSave(design, updated, newSelectedId, updatedSubs)) {
                                nodes = updated
                                subscriptionUrls = updatedSubs
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId, subscriptionUrls.isNotEmpty())
                            }
                        }
                        NodesDesign.Request.PreviewYaml -> {
                            val yaml = withContext(Dispatchers.IO) {
                                NodeConfigManager.buildMergedYaml(this@NodesActivity, nodes, selectedNodeId)
                            }
                            design.showMergedYamlPreview(yaml, nodes.size)
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadNodes(): List<ProxyNode> = withContext(Dispatchers.IO) {
        NodeConfigManager.loadNodes(this@NodesActivity)
    }

    private suspend fun loadSelectedNodeId(): String? = withContext(Dispatchers.IO) {
        NodeConfigManager.loadSelectedNodeId(this@NodesActivity)
    }

    private suspend fun loadSubscriptionUrls(): List<String> = withContext(Dispatchers.IO) {
        NodeConfigManager.loadSubscriptionUrls(this@NodesActivity)
    }

    private fun resolveSelectedId(nodes: List<ProxyNode>, preferredId: String?): String? {
        return NodeConfigManager.resolveEffectiveSelectedNode(nodes, preferredId)?.id
    }

    private suspend fun applyAndSave(
        design: NodesDesign,
        newNodes: List<ProxyNode>,
        newSelectedId: String?,
        newSubscriptionUrls: List<String>,
        isSelectionOnly: Boolean = false,
        isSync: Boolean = false,
    ): Boolean {
        val effectiveSelected = NodeConfigManager.resolveEffectiveSelectedNode(newNodes, newSelectedId)
        val mergedYaml = withContext(Dispatchers.IO) {
            NodeConfigManager.buildMergedYaml(this@NodesActivity, newNodes, effectiveSelected?.id)
        }

        return try {
            withProfile {
                val existing = queryAll().firstOrNull {
                    it.type == Profile.Type.File && it.name == NodeConfigManager.DEFAULT_PROFILE_NAME
                }
                val uuid = if (existing != null) {
                    patch(existing.uuid, existing.name, "", 0, null)
                    existing.uuid
                } else {
                    create(Profile.Type.File, NodeConfigManager.DEFAULT_PROFILE_NAME, "", null)
                }

                try {
                    withContext(Dispatchers.IO) {
                        val uri = FilesClient(this@NodesActivity).buildDocumentUri("$uuid/config.yaml")
                        contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(mergedYaml.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException("Unable to open config.yaml for writing")
                    }

                    commit(uuid)
                } catch (e: Exception) {
                    release(uuid)
                    throw e
                }

                queryByUUID(uuid)?.let { setActive(it) }
            }

            // Synchronize PROXY group selection in live Clash runtime / Room SelectionDao
            val targetName = effectiveSelected?.name ?: "Default-Direct"
            runCatching {
                withClash {
                    patchSelector("PROXY", targetName)
                }
            }

            withContext(Dispatchers.IO) {
                NodeConfigManager.saveNodes(this@NodesActivity, newNodes)
                NodeConfigManager.saveSelectedNodeId(this@NodesActivity, effectiveSelected?.id)
                NodeConfigManager.saveSubscriptionUrls(this@NodesActivity, newSubscriptionUrls)
            }

            if (WidgetRenderer.hasAnyWidget(this@NodesActivity)) {
                if (clashRunning) {
                    sendWidgetSettingsChanged()
                } else {
                    val todayProxy = runCatching {
                        withClash { queryTodayProxyTrafficTotal() }
                    }.getOrDefault(0L)
                    WidgetRenderer.updateAllWidgets(
                        this@NodesActivity,
                        WidgetRenderer.Snapshot(
                            mode = WidgetRenderer.Mode.Stopped,
                            nodeLabel = WidgetRenderer.resolveNodeLabel(this@NodesActivity),
                            todayProxyTotal = todayProxy,
                        ),
                    )
                }
            }

            when {
                newNodes.isEmpty() -> {
                    design.showToast(DesignR.string.nodes_reset_to_placeholder, ToastDuration.Long)
                }
                isSelectionOnly && effectiveSelected != null -> {
                    design.showToast(
                        getString(DesignR.string.format_node_selected, effectiveSelected.name),
                        ToastDuration.Short,
                    )
                }
                isSync -> {
                    design.showToast(
                        getString(DesignR.string.format_nodes_synced, newNodes.size),
                        ToastDuration.Long,
                    )
                }
                else -> {
                    design.showToast(
                        getString(DesignR.string.format_nodes_merged, newNodes.size),
                        ToastDuration.Long,
                    )
                }
            }
            true
        } catch (e: Exception) {
            design.showErrorDialog(e.message ?: e.toString())
            false
        }
    }
}
