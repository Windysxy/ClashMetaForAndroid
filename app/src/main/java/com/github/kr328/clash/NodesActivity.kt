package com.github.kr328.clash

import com.github.kr328.clash.design.NodesDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.remote.FilesClient
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.model.ProxyNode
import com.github.kr328.clash.service.node.NodeConfigManager
import com.github.kr328.clash.service.node.ProxyNodeUriParser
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
        var selectedNodeId = resolveSelectedId(nodes, loadSelectedNodeId())
        design.patchNodes(nodes, selectedNodeId)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it == Event.ActivityStart) {
                        nodes = loadNodes()
                        selectedNodeId = resolveSelectedId(nodes, loadSelectedNodeId())
                        design.patchNodes(nodes, selectedNodeId)
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        is NodesDesign.Request.Select -> {
                            if (req.node.id == selectedNodeId) return@onReceive
                            val newSelectedId = req.node.id
                            if (applyAndSave(design, nodes, newSelectedId, isSelectionOnly = true)) {
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId)
                            }
                        }
                        NodesDesign.Request.Add -> {
                            val created = design.showNodeEditor(null) ?: return@onReceive
                            val updated = nodes + created
                            val newSelectedId = selectedNodeId ?: created.id
                            if (applyAndSave(design, updated, newSelectedId)) {
                                nodes = updated
                                selectedNodeId = resolveSelectedId(nodes, newSelectedId)
                                design.patchNodes(nodes, selectedNodeId)
                            }
                        }
                        NodesDesign.Request.ImportUri -> {
                            val raw = design.showImportUriDialog() ?: return@onReceive
                            val imported = withContext(Dispatchers.Default) {
                                ProxyNodeUriParser.parseBatch(raw)
                            }
                            if (imported.isEmpty()) {
                                design.showToast(DesignR.string.nodes_import_none, ToastDuration.Short)
                                return@onReceive
                            }
                            val updated = nodes + imported
                            val newSelectedId = selectedNodeId ?: imported.first().id
                            if (applyAndSave(design, updated, newSelectedId)) {
                                nodes = updated
                                selectedNodeId = resolveSelectedId(nodes, newSelectedId)
                                design.patchNodes(nodes, selectedNodeId)
                            }
                        }
                        is NodesDesign.Request.Edit -> {
                            val edited = design.showNodeEditor(req.node) ?: return@onReceive
                            val updated = nodes.map { if (it.id == req.node.id) edited else it }
                            val newSelectedId = resolveSelectedId(updated, selectedNodeId)
                            if (applyAndSave(design, updated, newSelectedId)) {
                                nodes = updated
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId)
                            }
                        }
                        is NodesDesign.Request.Duplicate -> {
                            val copy = req.node.copy(
                                id = UUID.randomUUID().toString(),
                                name = "${req.node.name} Copy",
                            )
                            val updated = nodes + copy
                            val newSelectedId = resolveSelectedId(updated, selectedNodeId)
                            if (applyAndSave(design, updated, newSelectedId)) {
                                nodes = updated
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId)
                            }
                        }
                        is NodesDesign.Request.Delete -> {
                            val updated = nodes.filterNot { it.id == req.node.id }
                            val newSelectedId = resolveSelectedId(updated, selectedNodeId)
                            if (applyAndSave(design, updated, newSelectedId)) {
                                nodes = updated
                                selectedNodeId = newSelectedId
                                design.patchNodes(nodes, selectedNodeId)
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

    private fun resolveSelectedId(nodes: List<ProxyNode>, preferredId: String?): String? {
        return NodeConfigManager.resolveEffectiveSelectedNode(nodes, preferredId)?.id
    }

    private suspend fun applyAndSave(
        design: NodesDesign,
        newNodes: List<ProxyNode>,
        newSelectedId: String?,
        isSelectionOnly: Boolean = false,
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
