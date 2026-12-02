package com.github.kr328.clash.service.node

import android.content.Context
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.model.ProxyNode
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

object NodeConfigManager {
    const val DEFAULT_PROFILE_NAME = "Default (Shadowrocket Optimized)"
    private const val NODES_FILE_NAME = "custom_nodes.json"
    private const val SELECTED_NODE_FILE_NAME = "custom_nodes_selected.txt"
    private const val SUBSCRIPTIONS_FILE_NAME = "custom_node_subscriptions.json"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private fun nodesFile(context: Context): File = File(context.filesDir, NODES_FILE_NAME)
    private fun selectedNodeFile(context: Context): File = File(context.filesDir, SELECTED_NODE_FILE_NAME)
    private fun subscriptionsFile(context: Context): File = File(context.filesDir, SUBSCRIPTIONS_FILE_NAME)

    fun loadSubscriptionUrls(context: Context): List<String> {
        val file = subscriptionsFile(context)
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(
                ListSerializer(String.serializer()),
                file.readText()
            )
        }.getOrDefault(emptyList())
    }

    fun saveSubscriptionUrls(context: Context, urls: List<String>) {
        val clean = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val file = subscriptionsFile(context)
        if (clean.isEmpty()) {
            file.delete()
        } else {
            file.parentFile?.mkdirs()
            file.writeText(
                json.encodeToString(
                    ListSerializer(String.serializer()),
                    clean
                )
            )
        }
    }

    fun mergeSubscriptionNodes(
        existingNodes: List<ProxyNode>,
        sourceUrl: String,
        fetchedNodes: List<ProxyNode>,
    ): List<ProxyNode> {
        val kept = existingNodes.filterNot { it.sourceUrl == sourceUrl }
        return kept + fetchedNodes.map { it.copy(sourceUrl = sourceUrl) }
    }

    fun loadNodes(context: Context): List<ProxyNode> {
        val file = nodesFile(context)
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(ProxyNode.serializer()), file.readText())
        }.getOrDefault(emptyList())
    }

    fun saveNodes(context: Context, nodes: List<ProxyNode>) {
        val file = nodesFile(context)
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(ListSerializer(ProxyNode.serializer()), nodes))
    }

    fun loadSelectedNodeId(context: Context): String? {
        val file = selectedNodeFile(context)
        if (!file.exists()) return null
        return runCatching { file.readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()
    }

    fun saveSelectedNodeId(context: Context, nodeId: String?) {
        val file = selectedNodeFile(context)
        if (nodeId.isNullOrBlank()) {
            file.delete()
        } else {
            file.parentFile?.mkdirs()
            file.writeText(nodeId)
        }
    }

    fun resolveEffectiveSelectedNode(nodes: List<ProxyNode>, selectedNodeId: String?): ProxyNode? {
        if (nodes.isEmpty()) return null
        val uniqueNodes = deduplicateNames(nodes)
        return uniqueNodes.firstOrNull { it.id == selectedNodeId } ?: uniqueNodes.first()
    }

    fun buildMergedYaml(
        context: Context,
        nodes: List<ProxyNode>,
        selectedNodeId: String? = loadSelectedNodeId(context),
    ): String {
        val template = context.resources.openRawResource(R.raw.default_rules)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        return mergeWithTemplate(template, nodes, selectedNodeId)
    }

    fun mergeWithTemplate(
        templateYaml: String,
        nodes: List<ProxyNode>,
        selectedNodeId: String? = null,
    ): String {
        val lines = templateYaml.lines()
        val beforeProxies = mutableListOf<String>()
        val rulesAndAfter = mutableListOf<String>()

        var state = 0 // 0=before proxies, 1=in proxies/proxy-groups, 2=from rules onward
        for (line in lines) {
            if (state == 0 && (line.startsWith("# Built-in default proxy") || line.startsWith("proxies:"))) {
                state = 1
                continue
            }
            if (state == 1 && line.startsWith("rules:")) {
                state = 2
            }
            when (state) {
                0 -> beforeProxies.add(line)
                2 -> rulesAndAfter.add(line)
            }
        }

        // Trim trailing blank lines from header
        while (beforeProxies.isNotEmpty() && beforeProxies.last().isBlank()) {
            beforeProxies.removeAt(beforeProxies.lastIndex)
        }

        val sb = StringBuilder()
        sb.append(beforeProxies.joinToString("\n"))
        sb.append("\n\n")

        if (nodes.isEmpty()) {
            sb.appendLine("# No custom proxy nodes configured yet; using Direct placeholder.")
            sb.appendLine("proxies:")
            sb.appendLine("  - name: Default-Direct")
            sb.appendLine("    type: direct")
            sb.appendLine()
            sb.appendLine("proxy-groups:")
            sb.appendLine("  - name: PROXY")
            sb.appendLine("    type: select")
            sb.appendLine("    proxies:")
            sb.appendLine("      - Default-Direct")
            sb.appendLine("      - DIRECT")
        } else {
            val uniqueNodes = deduplicateNames(nodes)
            val selected = uniqueNodes.firstOrNull { it.id == selectedNodeId } ?: uniqueNodes.first()
            sb.appendLine("# Custom proxy nodes merged with built-in default routing rules")
            sb.appendLine("proxies:")
            for (node in uniqueNodes) {
                sb.append(renderProxyYaml(node))
            }
            sb.appendLine()
            sb.appendLine("proxy-groups:")
            sb.appendLine("  - name: PROXY")
            sb.appendLine("    type: select")
            sb.appendLine("    proxies:")
            // Put user-selected node first so it is the active default in PROXY
            sb.appendLine("      - ${quoteYaml(selected.name)}")
            for (node in uniqueNodes) {
                if (node.id != selected.id) {
                    sb.appendLine("      - ${quoteYaml(node.name)}")
                }
            }
            if (uniqueNodes.size >= 2) {
                sb.appendLine("      - AUTO")
            }
            sb.appendLine("      - DIRECT")

            if (uniqueNodes.size >= 2) {
                sb.appendLine("  - name: AUTO")
                sb.appendLine("    type: url-test")
                sb.appendLine("    url: https://www.gstatic.com/generate_204")
                sb.appendLine("    interval: 300")
                sb.appendLine("    tolerance: 50")
                sb.appendLine("    proxies:")
                for (node in uniqueNodes) {
                    sb.appendLine("      - ${quoteYaml(node.name)}")
                }
            }
        }

        sb.appendLine()
        sb.append(rulesAndAfter.joinToString("\n"))
        if (!sb.endsWith("\n")) {
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun deduplicateNames(nodes: List<ProxyNode>): List<ProxyNode> {
        val seen = mutableMapOf<String, Int>()
        return nodes.map { node ->
            val baseName = node.name.trim().ifBlank { "${node.protocolBadge()}-${node.server}:${node.port}" }
            val count = seen.getOrDefault(baseName, 0)
            seen[baseName] = count + 1
            val finalName = if (count == 0) baseName else "$baseName (${count + 1})"
            if (finalName == node.name) {
                node
            } else if (node.type == "raw" && node.rawYaml.isNotBlank()) {
                val updatedRaw = replaceYamlName(node.rawYaml, finalName)
                node.copy(name = finalName, rawYaml = updatedRaw)
            } else {
                node.copy(name = finalName)
            }
        }
    }

    private fun replaceYamlName(rawYaml: String, newName: String): String {
        val quoted = quoteYaml(newName)
        val regex = Regex("""((?:^|[{\s,-])name\s*:\s*)(?:"(?:[^"\\]|\\.)*"|'[^']*'|[^,\}\n#]+)""", RegexOption.MULTILINE)
        val match = regex.find(rawYaml) ?: return rawYaml
        return rawYaml.replaceRange(match.range, "${match.groupValues[1]}$quoted")
    }

    private fun renderProxyYaml(node: ProxyNode): String {
        val sb = StringBuilder()
        if (node.type == "raw") {
            val rawLines = node.rawYaml.lines().filter { it.isNotBlank() }
            if (rawLines.isNotEmpty()) {
                val baseIndent = rawLines.first().indexOfFirst { it != ' ' && it != '\t' }.coerceAtLeast(0)
                val normalized = rawLines.map { line ->
                    val spaces = line.indexOfFirst { it != ' ' && it != '\t' }.takeIf { it >= 0 } ?: 0
                    line.substring(minOf(spaces, baseIndent))
                }
                val first = normalized.first()
                if (first.startsWith("- ")) {
                    normalized.forEach { sb.appendLine("  $it") }
                } else {
                    sb.appendLine("  - $first")
                    normalized.drop(1).forEach { sb.appendLine("    $it") }
                }
            }
            return sb.toString()
        }

        sb.appendLine("  - name: ${quoteYaml(node.name)}")
        sb.appendLine("    type: ${node.type.lowercase()}")
        sb.appendLine("    server: ${quoteYaml(node.server.trim())}")
        sb.appendLine("    port: ${node.port}")

        when (node.type.lowercase()) {
            "ss" -> {
                sb.appendLine("    cipher: ${quoteYaml(node.cipher.ifBlank { "aes-256-gcm" })}")
                sb.appendLine("    password: ${quoteYaml(node.password)}")
                sb.appendLine("    udp: ${node.udp}")
            }
            "vmess" -> {
                sb.appendLine("    uuid: ${quoteYaml(node.password)}")
                sb.appendLine("    alterId: 0")
                sb.appendLine("    cipher: ${quoteYaml(node.cipher.ifBlank { "auto" })}")
                sb.appendLine("    udp: ${node.udp}")
                if (node.tls) {
                    sb.appendLine("    tls: true")
                    if (node.sni.isNotBlank()) sb.appendLine("    servername: ${quoteYaml(node.sni)}")
                    if (node.skipCertVerify) sb.appendLine("    skip-cert-verify: true")
                }
                if (node.fingerprint.isNotBlank()) {
                    sb.appendLine("    client-fingerprint: ${quoteYaml(node.fingerprint)}")
                }
                appendTransport(sb, node)
            }
            "vless" -> {
                sb.appendLine("    uuid: ${quoteYaml(node.password)}")
                sb.appendLine("    udp: ${node.udp}")
                if (node.flow.isNotBlank()) {
                    sb.appendLine("    flow: ${quoteYaml(node.flow)}")
                }
                if (node.tls || node.realityPublicKey.isNotBlank()) {
                    sb.appendLine("    tls: true")
                    if (node.sni.isNotBlank()) sb.appendLine("    servername: ${quoteYaml(node.sni)}")
                    if (node.skipCertVerify) sb.appendLine("    skip-cert-verify: true")
                }
                if (node.fingerprint.isNotBlank()) {
                    sb.appendLine("    client-fingerprint: ${quoteYaml(node.fingerprint)}")
                }
                if (node.realityPublicKey.isNotBlank()) {
                    sb.appendLine("    reality-opts:")
                    sb.appendLine("      public-key: ${quoteYaml(node.realityPublicKey)}")
                    if (node.realityShortId.isNotBlank()) {
                        sb.appendLine("      short-id: ${quoteYaml(node.realityShortId)}")
                    }
                }
                appendTransport(sb, node)
            }
            "trojan" -> {
                sb.appendLine("    password: ${quoteYaml(node.password)}")
                sb.appendLine("    udp: ${node.udp}")
                if (node.sni.isNotBlank()) sb.appendLine("    sni: ${quoteYaml(node.sni)}")
                if (node.skipCertVerify) sb.appendLine("    skip-cert-verify: true")
                if (node.fingerprint.isNotBlank()) {
                    sb.appendLine("    client-fingerprint: ${quoteYaml(node.fingerprint)}")
                }
                appendTransport(sb, node)
            }
            "hysteria2" -> {
                sb.appendLine("    password: ${quoteYaml(node.password)}")
                if (node.sni.isNotBlank()) sb.appendLine("    sni: ${quoteYaml(node.sni)}")
                if (node.skipCertVerify) sb.appendLine("    skip-cert-verify: true")
                if (node.obfs.isNotBlank()) {
                    sb.appendLine("    obfs: ${quoteYaml(node.obfs)}")
                    if (node.obfsPassword.isNotBlank()) {
                        sb.appendLine("    obfs-password: ${quoteYaml(node.obfsPassword)}")
                    }
                }
            }
            "socks5" -> {
                if (node.username.isNotBlank()) sb.appendLine("    username: ${quoteYaml(node.username)}")
                if (node.password.isNotBlank()) sb.appendLine("    password: ${quoteYaml(node.password)}")
                if (node.tls) {
                    sb.appendLine("    tls: true")
                    if (node.skipCertVerify) sb.appendLine("    skip-cert-verify: true")
                }
                sb.appendLine("    udp: ${node.udp}")
            }
            "http" -> {
                if (node.username.isNotBlank()) sb.appendLine("    username: ${quoteYaml(node.username)}")
                if (node.password.isNotBlank()) sb.appendLine("    password: ${quoteYaml(node.password)}")
                if (node.tls) {
                    sb.appendLine("    tls: true")
                    if (node.sni.isNotBlank()) sb.appendLine("    sni: ${quoteYaml(node.sni)}")
                    if (node.skipCertVerify) sb.appendLine("    skip-cert-verify: true")
                }
            }
        }

        // Append optional extra YAML fields (e.g. alpn, plugin, dialer-proxy)
        if (node.rawYaml.isNotBlank()) {
            for (extraLine in node.rawYaml.lines()) {
                if (extraLine.isNotBlank()) {
                    sb.appendLine("    $extraLine")
                }
            }
        }

        return sb.toString()
    }

    private fun appendTransport(sb: StringBuilder, node: ProxyNode) {
        when (node.network.lowercase()) {
            "ws" -> {
                sb.appendLine("    network: ws")
                sb.appendLine("    ws-opts:")
                sb.appendLine("      path: ${quoteYaml(node.wsPath.ifBlank { "/" })}")
                if (node.wsHost.isNotBlank()) {
                    sb.appendLine("      headers:")
                    sb.appendLine("        Host: ${quoteYaml(node.wsHost)}")
                }
            }
            "grpc" -> {
                sb.appendLine("    network: grpc")
                if (node.wsPath.isNotBlank()) {
                    sb.appendLine("    grpc-opts:")
                    sb.appendLine("      grpc-service-name: ${quoteYaml(node.wsPath)}")
                }
            }
            "h2" -> {
                sb.appendLine("    network: h2")
                sb.appendLine("    h2-opts:")
                sb.appendLine("      path: ${quoteYaml(node.wsPath.ifBlank { "/" })}")
                if (node.wsHost.isNotBlank()) {
                    sb.appendLine("      host:")
                    sb.appendLine("        - ${quoteYaml(node.wsHost)}")
                }
            }
            "xhttp" -> {
                sb.appendLine("    network: xhttp")
                sb.appendLine("    xhttp-opts:")
                sb.appendLine("      path: ${quoteYaml(node.wsPath.ifBlank { "/" })}")
                if (node.wsHost.isNotBlank()) {
                    sb.appendLine("      host: ${quoteYaml(node.wsHost)}")
                }
                if (node.xhttpMode.isNotBlank()) {
                    sb.appendLine("      mode: ${quoteYaml(node.xhttpMode)}")
                }
            }
        }
    }

    private fun quoteYaml(value: String): String {
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")
        return "\"$escaped\""
    }
}
