package com.github.kr328.clash.service.node

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom

class LanImportServer private constructor(
    private val serverSocket: ServerSocket,
    val url: String,
    private val token: String,
    val received: CompletableDeferred<String>,
) : Closeable {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    private var acceptJob: Job? = null

    private fun startAcceptLoop() {
        acceptJob = scope.launch {
            while (isActive && !serverSocket.isClosed && !received.isCompleted) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                launch {
                    runCatching { handleClient(client) }
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = BufferedInputStream(s.getInputStream())
            val requestLine = readLineCrlf(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0].uppercase()
            val rawPath = parts[1]
            val path = rawPath.substringBefore("?")
            val query = rawPath.substringAfter("?", "")

            var contentLength = 0
            while (true) {
                val line = readLineCrlf(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    if (key == "content-length") {
                        contentLength = value.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
                    }
                }
            }

            val queryParams = parseQueryParams(query)
            if (queryParams["t"] != token) {
                writeHtml(s, 403, "Forbidden", "<h3>Invalid session token</h3><p>Please rescan the QR code on your TV.</p>")
                return
            }

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    writeHtml(s, 200, "OK", renderFormHtml(token))
                }
                method == "POST" && path == "/submit" -> {
                    val bodyBytes = readExactBytes(input, contentLength)
                    val bodyStr = String(bodyBytes, Charsets.UTF_8)
                    val payload = extractContentPayload(bodyStr).trim()
                    if (payload.isEmpty()) {
                        writeHtml(s, 400, "Bad Request", renderResultHtml(false, "内容不能为空，请返回粘贴订阅链接或节点链接。"))
                    } else {
                        received.complete(payload)
                        writeHtml(s, 200, "OK", renderResultHtml(true, "已发送到 ClashMeta，请在电视上查看导入结果！"))
                    }
                }
                else -> {
                    writeHtml(s, 404, "Not Found", "<h3>404 Not Found</h3>")
                }
            }
        }
    }

    override fun close() {
        acceptJob?.cancel()
        runCatching { serverSocket.close() }
    }

    companion object {
        private const val MAX_BODY_BYTES = 512 * 1024

        fun start(): LanImportServer? {
            val lanIp = findLanIpv4Address() ?: return null
            val socket = runCatching { ServerSocket(0) }.getOrNull() ?: return null
            val token = generateToken()
            val url = "http://$lanIp:${socket.localPort}/?t=$token"
            val server = LanImportServer(
                serverSocket = socket,
                url = url,
                token = token,
                received = CompletableDeferred(),
            )
            server.startAcceptLoop()
            return server
        }

        private fun generateToken(): String {
            val bytes = ByteArray(4)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun findLanIpv4Address(): String? {
            val candidates = mutableListOf<Pair<Int, String>>()
            val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val name = iface.name.lowercase()
                if (!runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)) continue
                if (name.startsWith("tun") || name.startsWith("tap") || name.startsWith("ppp") || name.startsWith("rmnet") || name.startsWith("ccmni")) {
                    continue
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("172.19.0.") || ip.startsWith("28.") || ip.startsWith("198.18.")) continue
                    val priority = when {
                        (name.startsWith("eth") || name.startsWith("wlan")) && ip.startsWith("192.168.") -> 1
                        (name.startsWith("eth") || name.startsWith("wlan")) && addr.isSiteLocalAddress -> 2
                        ip.startsWith("192.168.") -> 3
                        addr.isSiteLocalAddress -> 4
                        else -> 5
                    }
                    candidates.add(priority to ip)
                }
            }
            return candidates.minByOrNull { it.first }?.second
        }

        private fun readLineCrlf(input: BufferedInputStream): String? {
            val buf = ByteArrayOutputStream()
            var sawAny = false
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (sawAny) buf.toString(Charsets.UTF_8.name()) else null
                }
                sawAny = true
                if (b == '\n'.code) break
                if (b != '\r'.code) buf.write(b)
                if (buf.size() > 8192) break
            }
            return buf.toString(Charsets.UTF_8.name())
        }

        private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
            if (length <= 0) return ByteArray(0)
            val result = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val read = input.read(result, offset, length - offset)
                if (read <= 0) break
                offset += read
            }
            return if (offset == length) result else result.copyOf(offset)
        }

        private fun parseQueryParams(query: String): Map<String, String> {
            if (query.isBlank()) return emptyMap()
            val map = HashMap<String, String>()
            for (pair in query.split('&')) {
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault("")
                    val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault("")
                    map[k] = v
                }
            }
            return map
        }

        private fun extractContentPayload(body: String): String {
            if (body.startsWith("content=") || body.contains("&content=")) {
                val params = parseQueryParams(body)
                return params["content"].orEmpty()
            }
            return body
        }

        private fun writeHtml(socket: Socket, statusCode: Int, statusText: String, html: String) {
            val bytes = html.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 $statusCode $statusText\r\n")
                append("Content-Type: text/html; charset=utf-8\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            runCatching {
                val out = socket.getOutputStream()
                out.write(header.toByteArray(Charsets.US_ASCII))
                out.write(bytes)
                out.flush()
            }
        }

        private fun renderFormHtml(token: String): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>ClashMeta 局域网导入</title>
<style>
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; padding: 20px; }
  .card { max-width: 520px; margin: 24px auto; background: #1e293b; border-radius: 16px; padding: 22px; box-shadow: 0 10px 30px rgba(0,0,0,.35); }
  h2 { margin: 0 0 8px 0; font-size: 20px; }
  p { margin: 0 0 16px 0; color: #94a3b8; font-size: 14px; line-height: 1.5; }
  textarea { width: 100%; box-sizing: border-box; min-height: 150px; border-radius: 12px; border: 1px solid #334155; background: #0f172a; color: #f8fafc; padding: 12px; font-size: 14px; outline: none; }
  textarea:focus { border-color: #3b82f6; }
  button { width: 100%; margin-top: 14px; padding: 13px; border: none; border-radius: 12px; background: #2563eb; color: #fff; font-size: 16px; font-weight: 600; cursor: pointer; }
  button:active { opacity: .85; }
</style>
</head>
<body>
  <div class="card">
    <h2>发送到 ClashMeta</h2>
    <p>粘贴订阅链接（http/https）、节点链接（vless / vmess / ss / trojan / hysteria2）或 Clash YAML，点击下方按钮即可直接发送到设备。</p>
    <form method="POST" action="/submit?t=$token">
      <textarea name="content" placeholder="http://... 或 vless://..." autofocus required></textarea>
      <button type="submit">发送到设备并导入</button>
    </form>
  </div>
</body>
</html>
        """.trimIndent()

        private fun renderResultHtml(success: Boolean, message: String): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>ClashMeta 局域网导入</title>
<style>
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; padding: 20px; }
  .card { max-width: 480px; margin: 48px auto; background: #1e293b; border-radius: 16px; padding: 26px; text-align: center; }
  .icon { font-size: 40px; margin-bottom: 12px; }
  p { color: #cbd5e1; font-size: 15px; line-height: 1.6; }
</style>
</head>
<body>
  <div class="card">
    <div class="icon">${if (success) "✅" else "⚠️"}</div>
    <p>$message</p>
  </div>
</body>
</html>
        """.trimIndent()
    }
}
