package com.github.kr328.clash.service.vps

import com.github.kr328.clash.service.node.LanImportServer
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
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom

data class VpsLanConfigPayload(
    val label: String,
    val veid: String,
    val apiKey: String,
)

class VpsLanConfigServer private constructor(
    private val serverSocket: ServerSocket,
    val url: String,
    private val token: String,
    val received: CompletableDeferred<VpsLanConfigPayload>,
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
                writeHtml(s, 403, "Forbidden", "<h3>无效会话令牌</h3><p>请重新扫描 ClashMeta 上的二维码。</p>")
                return
            }

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    writeHtml(s, 200, "OK", renderFormHtml(token))
                }
                method == "POST" && path == "/submit" -> {
                    val bodyBytes = readExactBytes(input, contentLength)
                    val params = parseQueryParams(String(bodyBytes, Charsets.UTF_8))
                    val label = params["label"].orEmpty().trim()
                    val veid = params["veid"].orEmpty().trim()
                    val apiKey = params["api_key"].orEmpty().trim()
                    if (veid.isEmpty() || apiKey.isEmpty()) {
                        writeHtml(s, 400, "Bad Request", renderResultHtml(false, "VEID 和 API Key 不能为空，请返回填写。"))
                    } else {
                        received.complete(VpsLanConfigPayload(label = label, veid = veid, apiKey = apiKey))
                        writeHtml(s, 200, "OK", renderResultHtml(true, "已发送到 ClashMeta，请在设备上查看 VPS 流量状态！"))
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
        private const val MAX_BODY_BYTES = 32 * 1024

        fun start(): VpsLanConfigServer? {
            val lanIp = LanImportServer.findLanIpv4Address() ?: return null
            val socket = runCatching { ServerSocket(0) }.getOrNull() ?: return null
            val token = generateToken()
            val url = "http://$lanIp:${socket.localPort}/?t=$token"
            val server = VpsLanConfigServer(
                serverSocket = socket,
                url = url,
                token = token,
                received = CompletableDeferred(),
            )
            server.startAcceptLoop()
            return server
        }

        private fun generateToken(): String {
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            val rng = SecureRandom()
            return buildString(8) {
                repeat(8) { append(alphabet[rng.nextInt(alphabet.length)]) }
            }
        }

        private fun readLineCrlf(input: BufferedInputStream): String? {
            val buf = ByteArrayOutputStream()
            var prev = -1
            while (true) {
                val b = input.read()
                if (b == -1) {
                    if (buf.size() == 0) return null
                    break
                }
                if (b == '\n'.code) break
                if (prev == '\r'.code) buf.write('\r'.code)
                if (b != '\r'.code) buf.write(b)
                prev = b
                if (buf.size() > 8192) break
            }
            return buf.toString("UTF-8")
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

        private fun parseQueryParams(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            val map = LinkedHashMap<String, String>()
            for (pair in raw.split("&")) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrNull() ?: continue
                val value = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull() ?: ""
                map[key] = value
            }
            return map
        }

        private fun writeHtml(socket: Socket, code: Int, reason: String, htmlBody: String) {
            val bytes = htmlBody.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 $code $reason\r\n")
                append("Content-Type: text/html; charset=utf-8\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
            val out = socket.getOutputStream()
            out.write(header)
            out.write(bytes)
            out.flush()
        }

        private fun renderFormHtml(token: String): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>ClashMeta 搬瓦工 VPS 配置</title>
<style>
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; padding: 20px; }
  .card { max-width: 520px; margin: 16px auto; background: #1e293b; border-radius: 16px; padding: 22px; box-shadow: 0 10px 30px rgba(0,0,0,0.35); }
  h1 { font-size: 20px; margin: 0 0 8px; }
  p { font-size: 13px; color: #94a3b8; line-height: 1.5; margin: 0 0 16px; }
  label { display: block; font-size: 13px; color: #cbd5e1; margin: 12px 0 6px; }
  input { width: 100%; box-sizing: border-box; border-radius: 10px; border: 1px solid #334155; background: #0f172a; color: #f8fafc; padding: 12px; font-size: 14px; font-family: ui-monospace, Menlo, monospace; }
  button { width: 100%; margin-top: 18px; padding: 14px; border: 0; border-radius: 12px; background: #3b82f6; color: #fff; font-size: 16px; font-weight: 600; cursor: pointer; }
</style>
</head>
<body>
  <div class="card">
    <h1>配置搬瓦工 KiwiVM API</h1>
    <p>信息仅通过局域网发送到当前 ClashMeta 设备并保存在本机私有存储中，不会上传任何外部服务器。</p>
    <form method="POST" action="/submit?t=$token">
      <label>备注名称（可选）</label>
      <input name="label" placeholder="例如：搬瓦工美西" autocomplete="off">
      <label>VEID（必填）</label>
      <input name="veid" inputmode="numeric" placeholder="例如：2257842" required autocomplete="off">
      <label>API Key（必填）</label>
      <input name="api_key" type="password" placeholder="粘贴 KiwiVM API Key" required autocomplete="off">
      <button type="submit">发送到设备并保存</button>
    </form>
  </div>
</body>
</html>
""".trimIndent()

        private fun renderResultHtml(success: Boolean, message: String): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>ClashMeta 搬瓦工 VPS 配置</title>
<style>
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; padding: 20px; }
  .card { max-width: 520px; margin: 40px auto; background: #1e293b; border-radius: 16px; padding: 26px; text-align: center; }
  .badge { font-size: 40px; margin-bottom: 12px; }
  p { font-size: 15px; line-height: 1.6; color: #e2e8f0; }
  a { display: inline-block; margin-top: 16px; color: #60a5fa; text-decoration: none; font-size: 14px; }
</style>
</head>
<body>
  <div class="card">
    <div class="badge">${if (success) "✅" else "⚠️"}</div>
    <p>$message</p>
    ${if (!success) "<a href=\"javascript:history.back()\">返回重试</a>" else ""}
  </div>
</body>
</html>
""".trimIndent()
    }
}
