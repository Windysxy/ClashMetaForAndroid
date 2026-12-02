package com.github.kr328.clash

import com.github.kr328.clash.design.NodesDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.remote.FilesClient
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.model.ProxyNode
import com.github.kr328.clash.service.node.NodeConfigManager
import com.github.kr328.clash.service.node.ProxyNodeUriParser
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
        design.patchNodes(nodes)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it == Event.ActivityStart) {
                        nodes = loadNodes()
                        design.patchNodes(nodes)
                    }
                }
                design.requests.onReceive { req ->
                    when (req) {
                        NodesDesign.Request.Add -> {
                            val created = design.showNodeEditor(null) ?: return@onReceive
                            val updated = nodes + created
                            if (applyAndSave(design, updated)) {
                                nodes = updated
                                design.patchNodes(nodes)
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
                            if (applyAndSave(design, updated)) {
                                nodes = updated
                                design.patchNodes(nodes)
                            }
                        }
                        is NodesDesign.Request.Edit -> {
                            val edited = design.showNodeEditor(req.node) ?: return@onReceive
                            val updated = nodes.map { if (it.id == req.node.id) edited else it }
                            if (applyAndSave(design, updated)) {
                                nodes = updated
                                design.patchNodes(nodes)
                            }
                        }
                        is NodesDesign.Request.Duplicate -> {
                            val copy = req.node.copy(
                                id = UUID.randomUUID().toString(),
                                name = "${req.node.name} Copy",
                            )
                            val updated = nodes + copy
                            if (applyAndSave(design, updated)) {
                                nodes = updated
                                design.patchNodes(nodes)
                            }
                        }
                        is NodesDesign.Request.Delete -> {
                            val updated = nodes.filterNot { it.id == req.node.id }
                            if (applyAndSave(design, updated)) {
                                nodes = updated
                                design.patchNodes(nodes)
                            }
                        }
                        NodesDesign.Request.PreviewYaml -> {
                            val yaml = withContext(Dispatchers.IO) {
                                NodeConfigManager.buildMergedYaml(this@NodesActivity, nodes)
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

    private suspend fun applyAndSave(design: NodesDesign, newNodes: List<ProxyNode>): Boolean {
        val mergedYaml = withContext(Dispatchers.IO) {
            NodeConfigManager.buildMergedYaml(this@NodesActivity, newNodes)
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

            withContext(Dispatchers.IO) {
                NodeConfigManager.saveNodes(this@NodesActivity, newNodes)
            }

            if (newNodes.isEmpty()) {
                design.showToast(DesignR.string.nodes_reset_to_placeholder, ToastDuration.Long)
            } else {
                design.showToast(
                    getString(DesignR.string.format_nodes_merged, newNodes.size),
                    ToastDuration.Long,
                )
            }
            true
        } catch (e: Exception) {
            design.showErrorDialog(e.message ?: e.toString())
            false
        }
    }
}
