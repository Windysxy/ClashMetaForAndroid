package com.github.kr328.clash.service.node

import android.net.Uri
import android.util.Base64
import com.github.kr328.clash.service.model.ProxyNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLDecoder

object ProxyNodeUriParser {
    private val json = Json { ignoreUnknownKeys = true }

    private val proxySchemes = listOf(
        "ss://", "vmess://", "vless://", "trojan://",
        "hysteria2://", "hy2://", "socks5://", "socks://"
    )

    fun isSubscriptionUrl(line: String): Boolean {
        val t = line.trim()
        return (t.startsWith("http://", ignoreCase = true) ||
            t.startsWith("https://", ignoreCase = true)) &&
            !t.contains(' ') && !t.contains('\t')
    }

    fun extractSubscriptionUrls(input: String): List<String> {
        return input.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && isSubscriptionUrl(it) }
            .distinct()
            .toList()
    }

    fun parseSubscriptionContent(content: String, sourceUrl: String = ""): List<ProxyNode> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return emptyList()

        // 1. Try Clash/mihomo YAML format if `proxies:` section is present
        val yamlNodes = parseClashYamlProxies(trimmed, sourceUrl)
        if (yamlNodes.isNotEmpty()) {
            return yamlNodes
        }

        // 2. Try URI list or Base64-encoded URI list
        return parseBatch(trimmed).map { node ->
            if (sourceUrl.isNotBlank()) node.copy(sourceUrl = sourceUrl) else node
        }
    }

    fun parseBatch(input: String): List<ProxyNode> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return emptyList()

        // If input looks like Clash YAML proxies, parse it directly
        val yamlNodes = parseClashYamlProxies(trimmed, "")
        if (yamlNodes.isNotEmpty()) {
            return yamlNodes
        }

        // If input has no known proxy URI schemes, try Base64-decoding
        val expanded = if (!containsKnownProxyScheme(trimmed)) {
            decodeBase64Safe(trimmed)?.takeIf { decoded ->
                containsKnownProxyScheme(decoded) || decoded.contains("proxies:")
            } ?: trimmed
        } else {
            trimmed
        }

        // Check again in case base64 decoded to Clash YAML
        if (expanded !== trimmed) {
            val decodedYaml = parseClashYamlProxies(expanded, "")
            if (decodedYaml.isNotEmpty()) {
                return decodedYaml
            }
        }

        val results = mutableListOf<ProxyNode>()
        for (rawLine in expanded.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || isSubscriptionUrl(line)) continue
            parseSingle(line)?.let { results.add(it) }
        }
        return results
    }

    fun parseClashYamlProxies(yamlText: String, sourceUrl: String): List<ProxyNode> {
        val lines = yamlText.lines()
        val proxiesStart = lines.indexOfFirst { it.trimEnd() == "proxies:" || it.trimStart().startsWith("proxies:") && !it.startsWith(" ") && !it.startsWith("\t") }
        if (proxiesStart < 0) return emptyList()

        val rawBlocks = mutableListOf<List<String>>()
        var currentBlock: MutableList<String>? = null
        var itemIndent = -1

        for (i in (proxiesStart + 1) until lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            val indent = line.indexOfFirst { it != ' ' && it != '\t' }.takeIf { it >= 0 } ?: continue

            // Reached next top-level YAML key (e.g. proxy-groups:, rules:, dns:)
            if (indent == 0 && !trimmed.startsWith("-")) {
                break
            }

            if (trimmed.startsWith("-")) {
                if (itemIndent < 0 || indent <= itemIndent) {
                    itemIndent = indent
                    currentBlock?.let { rawBlocks.add(it) }
                    currentBlock = mutableListOf(line)
                    continue
                }
            }

            currentBlock?.add(line)
        }
        currentBlock?.let { rawBlocks.add(it) }

        if (rawBlocks.isEmpty()) return emptyList()

        val nodes = mutableListOf<ProxyNode>()
        for (block in rawBlocks) {
            val normalized = normalizeYamlBlock(block)
            val joined = normalized.joinToString("\n")
            val name = extractYamlField(joined, "name") ?: continue
            val proto = extractYamlField(joined, "type") ?: ""
            val server = extractYamlField(joined, "server") ?: ""
            val port = extractYamlField(joined, "port")?.toIntOrNull() ?: 443

            // Skip built-in direct placeholder if present
            if (proto.equals("direct", ignoreCase = true) && name == "Default-Direct") continue

            nodes.add(
                ProxyNode(
                    name = name,
                    type = "raw",
                    server = server,
                    port = port,
                    rawYaml = joined,
                    rawProtocol = proto,
                    sourceUrl = sourceUrl,
                )
            )
        }
        return nodes
    }

    private fun normalizeYamlBlock(block: List<String>): List<String> {
        val nonEmpty = block.filter { it.isNotBlank() }
        if (nonEmpty.isEmpty()) return emptyList()
        val firstLine = nonEmpty.first()
        val baseIndent = firstLine.indexOfFirst { it != ' ' && it != '\t' }.coerceAtLeast(0)
        return nonEmpty.map { line ->
            val spaces = line.indexOfFirst { it != ' ' && it != '\t' }.takeIf { it >= 0 } ?: 0
            val drop = minOf(spaces, baseIndent)
            line.substring(drop)
        }
    }

    private fun extractYamlField(block: String, key: String): String? {
        // Matches both block style (`name: "Foo"` / `- name: Foo`) and flow style (`{name: "Foo", ...}`)
        val quotedRegex = Regex("""(?:^|[{\s,-])$key\s*:\s*(?:"((?:[^"\\]|\\.)*)"|'([^']*)')""", RegexOption.MULTILINE)
        quotedRegex.find(block)?.let { m ->
            val v = m.groupValues[1].ifEmpty { m.groupValues[2] }
            if (v.isNotEmpty()) return v.replace("\\\"", "\"").replace("\\\\", "\\")
        }
        val plainRegex = Regex("""(?:^|[{\s,-])$key\s*:\s*([^,\}\n#]+)""", RegexOption.MULTILINE)
        plainRegex.find(block)?.let { m ->
            val v = m.groupValues[1].trim()
            if (v.isNotEmpty()) return v
        }
        return null
    }

    fun parseSingle(rawUri: String): ProxyNode? {
        val uriStr = rawUri.trim()
        return when {
            uriStr.startsWith("ss://", ignoreCase = true) -> parseShadowsocks(uriStr)
            uriStr.startsWith("vmess://", ignoreCase = true) -> parseVmess(uriStr)
            uriStr.startsWith("vless://", ignoreCase = true) -> parseVless(uriStr)
            uriStr.startsWith("trojan://", ignoreCase = true) -> parseTrojan(uriStr)
            uriStr.startsWith("hysteria2://", ignoreCase = true) ||
                uriStr.startsWith("hy2://", ignoreCase = true) -> parseHysteria2(uriStr)
            uriStr.startsWith("socks5://", ignoreCase = true) ||
                uriStr.startsWith("socks://", ignoreCase = true) -> parseSocks5(uriStr)
            else -> null
        }
    }

    private fun containsKnownProxyScheme(text: String): Boolean {
        val lower = text.lowercase()
        return proxySchemes.any { lower.contains(it) }
    }

    private fun parseShadowsocks(uriStr: String): ProxyNode? {
        val body = uriStr.substringAfter("://")
        val fragment = body.substringAfter("#", "").let { decodeUrl(it) }
        val mainPart = body.substringBefore("#").substringBefore("?")

        val method: String
        val password: String
        val server: String
        val port: Int

        if (mainPart.contains("@")) {
            val userInfoRaw = mainPart.substringBefore("@")
            val hostPort = mainPart.substringAfter("@")
            val decodedUserInfo = if (userInfoRaw.contains(":")) {
                decodeUrl(userInfoRaw)
            } else {
                decodeBase64Safe(userInfoRaw) ?: return null
            }
            method = decodedUserInfo.substringBefore(":")
            password = decodedUserInfo.substringAfter(":", "")
            val (h, p) = parseHostPort(hostPort) ?: return null
            server = h
            port = p
        } else {
            val decoded = decodeBase64Safe(mainPart) ?: return null
            val userInfo = decoded.substringBeforeLast("@")
            val hostPort = decoded.substringAfterLast("@", "")
            if (hostPort.isEmpty()) return null
            method = userInfo.substringBefore(":")
            password = userInfo.substringAfter(":", "")
            val (h, p) = parseHostPort(hostPort) ?: return null
            server = h
            port = p
        }

        if (server.isBlank() || port <= 0 || method.isBlank()) return null
        val name = fragment.ifBlank { "SS-$server:$port" }
        return ProxyNode(
            name = name,
            type = "ss",
            server = server,
            port = port,
            password = password,
            cipher = method,
            udp = true,
        )
    }

    private fun parseVmess(uriStr: String): ProxyNode? {
        val encoded = uriStr.substringAfter("://").substringBefore("#").trim()
        val decoded = decodeBase64Safe(encoded) ?: return null
        val obj = runCatching { json.decodeFromString(JsonObject.serializer(), decoded) }.getOrNull()
            ?: return null

        fun str(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        val server = str("add")
        val port = str("port").toIntOrNull() ?: return null
        val uuid = str("id")
        if (server.isBlank() || uuid.isBlank()) return null

        val name = str("ps").ifBlank { "VMess-$server:$port" }
        val cipher = str("scy").ifBlank { "auto" }
        val tls = str("tls").equals("tls", ignoreCase = true)
        val sni = str("sni").ifBlank { str("host") }
        val network = str("net").lowercase().takeIf { it in listOf("ws", "grpc", "h2") }.orEmpty()
        val wsPath = str("path")
        val wsHost = str("host")
        val fp = str("fp")

        return ProxyNode(
            name = name,
            type = "vmess",
            server = server,
            port = port,
            password = uuid,
            cipher = cipher,
            tls = tls,
            sni = sni,
            network = network,
            wsPath = wsPath,
            wsHost = wsHost,
            fingerprint = fp,
            udp = true,
        )
    }

    private fun parseVless(uriStr: String): ProxyNode? {
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        val server = uri.host?.trim().orEmpty()
        val port = uri.port.takeIf { it > 0 } ?: 443
        val uuid = uri.userInfo?.let { decodeUrl(it) }.orEmpty()
        if (server.isBlank() || uuid.isBlank()) return null

        val name = uri.fragment?.let { decodeUrl(it) }.orEmpty().ifBlank { "VLESS-$server:$port" }
        val security = uri.getQueryParameter("security").orEmpty().lowercase()
        val tls = security == "tls" || security == "reality"
        val sni = uri.getQueryParameter("sni").orEmpty()
        val fp = uri.getQueryParameter("fp").orEmpty()
        val flow = uri.getQueryParameter("flow").orEmpty()
        val pbk = uri.getQueryParameter("pbk").orEmpty()
        val sid = uri.getQueryParameter("sid").orEmpty()
        val rawNet = uri.getQueryParameter("type").orEmpty().lowercase()
        val network = when (rawNet) {
            "ws", "grpc", "h2", "xhttp" -> rawNet
            "splithttp" -> "xhttp"
            else -> ""
        }
        val path = uri.getQueryParameter("path").orEmpty().ifBlank { uri.getQueryParameter("serviceName").orEmpty() }
        val host = uri.getQueryParameter("host").orEmpty()
        val xhttpMode = uri.getQueryParameter("mode").orEmpty()
        val insecure = uri.getQueryParameter("allowInsecure") == "1" ||
            uri.getQueryParameter("insecure") == "1"

        return ProxyNode(
            name = name,
            type = "vless",
            server = server,
            port = port,
            password = uuid,
            tls = tls,
            sni = sni,
            skipCertVerify = insecure,
            network = network,
            wsPath = path,
            wsHost = host,
            xhttpMode = xhttpMode,
            flow = flow,
            fingerprint = fp,
            realityPublicKey = pbk,
            realityShortId = sid,
            udp = true,
        )
    }

    private fun parseTrojan(uriStr: String): ProxyNode? {
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        val server = uri.host?.trim().orEmpty()
        val port = uri.port.takeIf { it > 0 } ?: 443
        val password = uri.userInfo?.let { decodeUrl(it) }.orEmpty()
        if (server.isBlank() || password.isBlank()) return null

        val name = uri.fragment?.let { decodeUrl(it) }.orEmpty().ifBlank { "Trojan-$server:$port" }
        val sni = uri.getQueryParameter("sni").orEmpty().ifBlank { uri.getQueryParameter("peer").orEmpty() }
        val insecure = uri.getQueryParameter("allowInsecure") == "1" ||
            uri.getQueryParameter("insecure") == "1"
        val network = uri.getQueryParameter("type").orEmpty().lowercase().takeIf { it in listOf("ws", "grpc") }.orEmpty()
        val path = uri.getQueryParameter("path").orEmpty().ifBlank { uri.getQueryParameter("serviceName").orEmpty() }
        val host = uri.getQueryParameter("host").orEmpty()
        val fp = uri.getQueryParameter("fp").orEmpty()

        return ProxyNode(
            name = name,
            type = "trojan",
            server = server,
            port = port,
            password = password,
            tls = true,
            sni = sni,
            skipCertVerify = insecure,
            network = network,
            wsPath = path,
            wsHost = host,
            fingerprint = fp,
            udp = true,
        )
    }

    private fun parseHysteria2(uriStr: String): ProxyNode? {
        val normalized = if (uriStr.startsWith("hy2://", ignoreCase = true)) {
            "hysteria2://" + uriStr.substringAfter("://")
        } else {
            uriStr
        }
        val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return null
        val server = uri.host?.trim().orEmpty()
        val port = uri.port.takeIf { it > 0 } ?: 443
        val password = uri.userInfo?.let { decodeUrl(it) }.orEmpty()
        if (server.isBlank() || password.isBlank()) return null

        val name = uri.fragment?.let { decodeUrl(it) }.orEmpty().ifBlank { "HY2-$server:$port" }
        val sni = uri.getQueryParameter("sni").orEmpty()
        val insecure = uri.getQueryParameter("insecure") == "1" ||
            uri.getQueryParameter("allowInsecure") == "1"
        val obfs = uri.getQueryParameter("obfs").orEmpty()
        val obfsPassword = uri.getQueryParameter("obfs-password").orEmpty()

        return ProxyNode(
            name = name,
            type = "hysteria2",
            server = server,
            port = port,
            password = password,
            tls = true,
            sni = sni,
            skipCertVerify = insecure,
            obfs = obfs,
            obfsPassword = obfsPassword,
            udp = true,
        )
    }

    private fun parseSocks5(uriStr: String): ProxyNode? {
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        val server = uri.host?.trim().orEmpty()
        val port = uri.port.takeIf { it > 0 } ?: 1080
        if (server.isBlank()) return null

        val userInfo = uri.userInfo?.let { decodeUrl(it) }.orEmpty()
        val username = userInfo.substringBefore(":", "")
        val password = userInfo.substringAfter(":", "")
        val name = uri.fragment?.let { decodeUrl(it) }.orEmpty().ifBlank { "SOCKS5-$server:$port" }

        return ProxyNode(
            name = name,
            type = "socks5",
            server = server,
            port = port,
            username = username,
            password = password,
            udp = true,
        )
    }

    private fun parseHostPort(hostPort: String): Pair<String, Int>? {
        val cleaned = hostPort.trim().substringBefore("/")
        return if (cleaned.startsWith("[")) {
            val endBracket = cleaned.indexOf(']')
            if (endBracket < 0) return null
            val host = cleaned.substring(1, endBracket)
            val port = cleaned.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: return null
            host to port
        } else {
            val colon = cleaned.lastIndexOf(':')
            if (colon <= 0) return null
            val host = cleaned.substring(0, colon)
            val port = cleaned.substring(colon + 1).toIntOrNull() ?: return null
            host to port
        }
    }

    private fun decodeUrl(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun decodeBase64Safe(input: String): String? {
        val clean = input.trim().replace("\r", "").replace("\n", "")
        if (clean.isEmpty()) return null
        val normalized = clean.replace('-', '+').replace('_', '/')
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            else -> normalized
        }
        return runCatching {
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }
}
