package com.github.kr328.clash.service.clash.module

import android.app.Service
import android.os.Build
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.data.AppProxyTrafficAggregate
import com.github.kr328.clash.service.data.TrafficStatsDao
import com.github.kr328.clash.service.node.LanImportServer
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.widget.WidgetRenderer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LanDashboardModule(service: Service) : Module<Unit>(service) {
    private val store = ServiceStore(service)
    private val serverLock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var serverScope: CoroutineScope? = null

    @Volatile
    private var acceptJob: Job? = null

    private data class CachedDbSnapshot(
        val fetchedAtMs: Long,
        val dateKey: String,
        val sessionId: Long,
        val sessionStartedAt: Long,
        val todayProxyTotal: Long,
        val todayApps: List<AppProxyTrafficAggregate>,
        val sessionApps: List<AppProxyTrafficAggregate>,
    )

    @Volatile
    private var cachedDb: CachedDbSnapshot? = null

    private fun startServerIfNeeded() {
        synchronized(serverLock) {
            if (!store.lanTrafficDashboard) {
                stopServerLocked()
                return
            }
            if (serverSocket != null && serverSocket?.isClosed == false) {
                return
            }

            val socket = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DEFAULT_PORT))
                }
            }.onFailure { e ->
                Log.w("LanDashboardModule bind port $DEFAULT_PORT failed: ${e.message}", e)
            }.getOrNull() ?: return

            val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
                Log.w("LanDashboardModule uncaught socket error: ${throwable.message}")
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
            serverSocket = socket
            serverScope = scope
            acceptJob = scope.launch {
                val lanIp = LanImportServer.findLanIpv4Address() ?: "0.0.0.0"
                Log.i("LanDashboardModule listening on http://$lanIp:$DEFAULT_PORT")
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch {
                        runCatching { handleClient(client) }
                    }
                }
            }
        }
    }

    private fun stopServerLocked() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverScope?.cancel()
        serverScope = null
    }

    private fun stopServer() {
        synchronized(serverLock) {
            stopServerLocked()
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5_000
            val input = BufferedInputStream(s.getInputStream())
            val requestLine = readLineCrlf(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0].uppercase(Locale.US)
            val rawPath = parts[1]
            val path = rawPath.substringBefore("?")
            val query = rawPath.substringAfter("?", "")

            while (true) {
                val line = readLineCrlf(input) ?: break
                if (line.isEmpty()) break
            }

            if (method != "GET" && method != "HEAD") {
                writeResponse(
                    socket = s,
                    statusCode = 405,
                    statusText = "Method Not Allowed",
                    contentType = "text/plain; charset=utf-8",
                    body = "Method Not Allowed".toByteArray(Charsets.UTF_8),
                    headOnly = false,
                )
                return
            }

            val headOnly = method == "HEAD"
            when (path) {
                "/", "/index.html" -> {
                    writeResponse(
                        socket = s,
                        statusCode = 200,
                        statusText = "OK",
                        contentType = "text/html; charset=utf-8",
                        body = DASHBOARD_HTML.toByteArray(Charsets.UTF_8),
                        headOnly = headOnly,
                    )
                }
                "/api/stats" -> {
                    val json = buildStatsJson().toString()
                    writeResponse(
                        socket = s,
                        statusCode = 200,
                        statusText = "OK",
                        contentType = "application/json; charset=utf-8",
                        body = json.toByteArray(Charsets.UTF_8),
                        headOnly = headOnly,
                    )
                }
                "/api/domains" -> {
                    val params = parseQueryParams(query)
                    val scope = params["scope"] ?: "session"
                    val appKey = params["app"].orEmpty()
                    val json = buildDomainsJson(scope, appKey).toString()
                    writeResponse(
                        socket = s,
                        statusCode = 200,
                        statusText = "OK",
                        contentType = "application/json; charset=utf-8",
                        body = json.toByteArray(Charsets.UTF_8),
                        headOnly = headOnly,
                    )
                }
                "/favicon.ico" -> {
                    writeResponse(
                        socket = s,
                        statusCode = 204,
                        statusText = "No Content",
                        contentType = "image/x-icon",
                        body = ByteArray(0),
                        headOnly = true,
                    )
                }
                else -> {
                    writeResponse(
                        socket = s,
                        statusCode = 404,
                        statusText = "Not Found",
                        contentType = "application/json; charset=utf-8",
                        body = JSONObject().put("error", "not_found").toString().toByteArray(Charsets.UTF_8),
                        headOnly = headOnly,
                    )
                }
            }
        }
    }

    private fun getCachedDbSnapshot(): CachedDbSnapshot {
        val now = System.currentTimeMillis()
        val current = cachedDb
        if (current != null && now - current.fetchedAtMs < DB_CACHE_TTL_MS) {
            return current
        }

        val dateKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val sessionId = TrafficStatsModule.activeSessionId()
        val dao = TrafficStatsDao()

        val todayProxyTotal = runCatching { dao.queryProxyTotalForDate(dateKey) }.getOrDefault(0L)
        val todayApps = runCatching { dao.queryAppTrafficByPrefix(dateKey).take(MAX_APP_ITEMS) }.getOrDefault(emptyList())
        val sessionApps = if (sessionId > 0L) {
            runCatching { dao.querySessionAppTraffic(sessionId).take(MAX_APP_ITEMS) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val startedAt = runCatching {
            dao.querySessions(1).firstOrNull { it.active }?.startedAt ?: 0L
        }.getOrDefault(0L)

        val fresh = CachedDbSnapshot(
            fetchedAtMs = now,
            dateKey = dateKey,
            sessionId = sessionId,
            sessionStartedAt = startedAt,
            todayProxyTotal = todayProxyTotal,
            todayApps = todayApps,
            sessionApps = sessionApps,
        )
        cachedDb = fresh
        return fresh
    }

    private fun buildStatsJson(): JSONObject {
        val split = runCatching { Clash.querySplitTraffic() }.getOrNull()
        val db = getCachedDbSnapshot()
        val now = System.currentTimeMillis()

        val sessionProxyUp = split?.proxyUpTotal ?: 0L
        val sessionProxyDown = split?.proxyDownTotal ?: 0L
        val sessionProxyTotal = split?.proxyTotal ?: 0L
        val sessionDirectUp = split?.directUpTotal ?: 0L
        val sessionDirectDown = split?.directDownTotal ?: 0L
        val sessionDirectTotal = split?.directTotal ?: 0L

        // Keep today total at least >= live session proxy total before the next 3s DB flush
        val effectiveTodayProxyTotal = maxOf(db.todayProxyTotal, sessionProxyTotal)

        return JSONObject().apply {
            put("running", StatusProvider.serviceRunning)
            put("device", Build.MODEL ?: "Android")
            put("lanIp", LanImportServer.findLanIpv4Address() ?: "")
            put("port", DEFAULT_PORT)
            put("profile", StatusProvider.currentProfile ?: "")
            put("node", runCatching { WidgetRenderer.resolveNodeLabel(service) }.getOrDefault(""))
            put("timestamp", now)
            put("live", JSONObject().apply {
                put("proxyUpSpeed", split?.proxyUpNow ?: 0L)
                put("proxyDownSpeed", split?.proxyDownNow ?: 0L)
                put("directUpSpeed", split?.directUpNow ?: 0L)
                put("directDownSpeed", split?.directDownNow ?: 0L)
            })
            put("session", JSONObject().apply {
                put("id", db.sessionId)
                put("startedAt", db.sessionStartedAt)
                put("proxyUp", sessionProxyUp)
                put("proxyDown", sessionProxyDown)
                put("proxyTotal", sessionProxyTotal)
                put("directUp", sessionDirectUp)
                put("directDown", sessionDirectDown)
                put("directTotal", sessionDirectTotal)
            })
            put("today", JSONObject().apply {
                put("date", db.dateKey)
                put("proxyTotal", effectiveTodayProxyTotal)
                put("apps", appsToJson(db.todayApps))
            })
            put("sessionApps", appsToJson(db.sessionApps))
        }
    }

    private fun appsToJson(apps: List<AppProxyTrafficAggregate>): JSONArray {
        return JSONArray().apply {
            for (app in apps) {
                put(
                    JSONObject().apply {
                        put("appKey", app.appKey)
                        put("appLabel", app.appLabel)
                        put("upload", app.upload)
                        put("download", app.download)
                        put("total", app.upload + app.download)
                    }
                )
            }
        }
    }

    private fun buildDomainsJson(scope: String, appKey: String): JSONObject {
        if (appKey.isBlank()) {
            return JSONObject().put("domains", JSONArray())
        }
        val dao = TrafficStatsDao()
        val rows = runCatching {
            if (scope == "today") {
                val dateKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                dao.queryAppDomainTrafficByPrefix(dateKey, appKey)
            } else {
                val sid = TrafficStatsModule.activeSessionId()
                if (sid > 0L) dao.querySessionAppDomainTraffic(sid, appKey) else emptyList()
            }
        }.getOrDefault(emptyList()).take(MAX_DOMAIN_ITEMS)

        val arr = JSONArray().apply {
            for (row in rows) {
                put(
                    JSONObject().apply {
                        put("host", row.host)
                        put("rule", row.rule)
                        put("node", row.node)
                        put("upload", row.upload)
                        put("download", row.download)
                        put("total", row.upload + row.download)
                    }
                )
            }
        }
        return JSONObject().apply {
            put("scope", scope)
            put("appKey", appKey)
            put("domains", arr)
        }
    }

    override suspend fun run() = coroutineScope {
        val configChanged = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_LAN_DASHBOARD_CHANGED)
        }

        try {
            withContext(Dispatchers.IO) {
                startServerIfNeeded()
            }

            while (true) {
                select<Unit> {
                    configChanged.onReceive {
                        withContext(Dispatchers.IO) {
                            startServerIfNeeded()
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                stopServer()
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 19090
        private const val DB_CACHE_TTL_MS = 2_000L
        private const val MAX_APP_ITEMS = 25
        private const val MAX_DOMAIN_ITEMS = 30

        fun buildDashboardUrl(): String? {
            val ip = LanImportServer.findLanIpv4Address() ?: return null
            return "http://$ip:$DEFAULT_PORT"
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

        private fun writeResponse(
            socket: Socket,
            statusCode: Int,
            statusText: String,
            contentType: String,
            body: ByteArray,
            headOnly: Boolean,
        ) {
            val header = buildString {
                append("HTTP/1.1 $statusCode $statusText\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            runCatching {
                val out = socket.getOutputStream()
                out.write(header.toByteArray(Charsets.US_ASCII))
                if (!headOnly && body.isNotEmpty()) {
                    out.write(body)
                }
                out.flush()
            }
        }

        private val DASHBOARD_HTML = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
<meta name="apple-mobile-web-app-capable" content="yes" />
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent" />
<meta name="theme-color" content="#0b1120" />
<title>ClashMeta 实时代理流量</title>
<style>
  :root {
    --bg: #0b1120;
    --card: #131c31;
    --card-2: #19243d;
    --border: rgba(148, 163, 184, 0.14);
    --text: #f1f5f9;
    --muted: #94a3b8;
    --accent: #38bdf8;
    --green: #34d399;
    --amber: #fbbf24;
    --purple: #a78bfa;
    --red: #f87171;
  }
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  body {
    margin: 0;
    padding: 16px 14px 36px;
    background: var(--bg);
    color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "PingFang SC", "Helvetica Neue", Roboto, sans-serif;
    line-height: 1.45;
  }
  .wrap { max-width: 640px; margin: 0 auto; }
  .header {
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
    margin-bottom: 14px;
  }
  .title-block { min-width: 0; }
  .title-row { display: flex; align-items: center; gap: 8px; }
  .dot {
    width: 9px; height: 9px; border-radius: 50%; background: var(--green);
    box-shadow: 0 0 10px rgba(52, 211, 153, 0.8); flex-shrink: 0;
  }
  .dot.offline { background: var(--red); box-shadow: 0 0 10px rgba(248, 113, 113, 0.8); }
  h1 { margin: 0; font-size: 18px; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .sub { font-size: 12px; color: var(--muted); margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .btn {
    border: 1px solid var(--border); background: var(--card); color: var(--text);
    border-radius: 10px; padding: 7px 12px; font-size: 12px; font-weight: 600; cursor: pointer; flex-shrink: 0;
  }
  .btn:active { opacity: 0.75; }
  .grid-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 10px; }
  .card {
    background: var(--card); border: 1px solid var(--border); border-radius: 16px;
    padding: 14px 15px; margin-bottom: 10px;
  }
  .grid-2 .card { margin-bottom: 0; }
  .label { font-size: 12px; color: var(--muted); margin-bottom: 4px; display: flex; justify-content: space-between; align-items: center; }
  .big { font-size: 24px; font-weight: 700; font-variant-numeric: tabular-nums; letter-spacing: -0.02em; }
  .big.down { color: var(--green); }
  .big.up { color: var(--accent); }
  .big.proxy { color: #e2e8f0; }
  .meta { font-size: 12px; color: var(--muted); margin-top: 4px; font-variant-numeric: tabular-nums; }
  .spark-wrap { margin-top: 10px; height: 52px; width: 100%; }
  .spark-wrap svg { width: 100%; height: 100%; display: block; }
  .ratio-bar {
    height: 7px; border-radius: 999px; background: rgba(148,163,184,0.18);
    overflow: hidden; margin-top: 10px; display: flex;
  }
  .ratio-proxy { background: linear-gradient(90deg, #38bdf8, #34d399); transition: width 0.35s ease; }
  .ratio-legend { display: flex; justify-content: space-between; font-size: 11.5px; color: var(--muted); margin-top: 6px; font-variant-numeric: tabular-nums; }
  .tabs {
    display: flex; gap: 8px; margin-bottom: 12px; background: rgba(15, 23, 42, 0.7);
    padding: 4px; border-radius: 12px; border: 1px solid var(--border);
  }
  .tab {
    flex: 1; text-align: center; padding: 7px 10px; border-radius: 9px; font-size: 13px;
    font-weight: 600; color: var(--muted); cursor: pointer; border: none; background: transparent;
  }
  .tab.active { background: var(--card-2); color: var(--text); }
  .app-list { display: flex; flex-direction: column; gap: 8px; }
  .app-item {
    background: var(--card-2); border: 1px solid var(--border); border-radius: 12px;
    padding: 11px 12px; cursor: pointer;
  }
  .app-top { display: flex; justify-content: space-between; align-items: baseline; gap: 8px; }
  .app-name { font-size: 14px; font-weight: 600; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .app-total { font-size: 14px; font-weight: 700; color: var(--accent); font-variant-numeric: tabular-nums; flex-shrink: 0; }
  .app-sub { display: flex; justify-content: space-between; font-size: 11.5px; color: var(--muted); margin-top: 3px; font-variant-numeric: tabular-nums; }
  .app-bar { height: 4px; border-radius: 99px; background: rgba(148,163,184,0.16); margin-top: 7px; overflow: hidden; }
  .app-bar-fill { height: 100%; border-radius: 99px; background: linear-gradient(90deg, #38bdf8, #818cf8); }
  .domains {
    margin-top: 10px; padding-top: 9px; border-top: 1px dashed rgba(148,163,184,0.2);
    display: flex; flex-direction: column; gap: 6px;
  }
  .dom-row { display: flex; justify-content: space-between; gap: 8px; font-size: 12px; }
  .dom-host { color: #cbd5e1; word-break: break-all; }
  .dom-val { color: var(--green); font-variant-numeric: tabular-nums; flex-shrink: 0; font-weight: 600; }
  .dom-tag { font-size: 10.5px; color: var(--muted); margin-top: 1px; }
  .empty { text-align: center; color: var(--muted); padding: 20px 8px; font-size: 13px; }
  .footer { text-align: center; font-size: 11.5px; color: var(--muted); margin-top: 14px; }
</style>
</head>
<body>
<div class="wrap">
  <div class="header">
    <div class="title-block">
      <div class="title-row">
        <span id="statusDot" class="dot"></span>
        <h1 id="deviceTitle">ClashMeta 实时流量</h1>
      </div>
      <div id="nodeSub" class="sub">正在连接设备...</div>
    </div>
    <button id="pauseBtn" class="btn" type="button">暂停</button>
  </div>

  <div class="card">
    <div class="label">
      <span>实时代理速率</span>
      <span id="directSpeed">直连 ↓ 0 B/s</span>
    </div>
    <div style="display:flex; justify-content:space-between; align-items:baseline; gap:12px;">
      <div>
        <div style="font-size:11px; color:var(--muted);">下载 ↓</div>
        <div id="downSpeed" class="big down">0 B/s</div>
      </div>
      <div style="text-align:right;">
        <div style="font-size:11px; color:var(--muted);">上传 ↑</div>
        <div id="upSpeed" class="big up">0 B/s</div>
      </div>
    </div>
    <div class="spark-wrap">
      <svg id="sparkSvg" viewBox="0 0 300 52" preserveAspectRatio="none">
        <defs>
          <linearGradient id="sparkGrad" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stop-color="#34d399" stop-opacity="0.35" />
            <stop offset="100%" stop-color="#34d399" stop-opacity="0.0" />
          </linearGradient>
        </defs>
        <path id="sparkArea" fill="url(#sparkGrad)" d="" />
        <path id="sparkLine" fill="none" stroke="#34d399" stroke-width="2" stroke-linejoin="round" d="" />
      </svg>
    </div>
  </div>

  <div class="grid-2">
    <div class="card">
      <div class="label"><span>本次代理消耗</span></div>
      <div id="sessionProxy" class="big proxy">0 B</div>
      <div id="sessionBreakdown" class="meta">↑ 0 B · ↓ 0 B</div>
    </div>
    <div class="card">
      <div class="label"><span>今日代理总计</span></div>
      <div id="todayProxy" class="big proxy">0 B</div>
      <div id="sessionDuration" class="meta">运行时长 --</div>
    </div>
  </div>

  <div class="card" style="margin-top:10px;">
    <div class="label">
      <span>本次流量占比（代理 vs 直连）</span>
      <span id="ratioPct">代理 0%</span>
    </div>
    <div class="ratio-bar"><div id="ratioFill" class="ratio-proxy" style="width:0%"></div></div>
    <div class="ratio-legend">
      <span id="ratioProxyTxt">代理 0 B</span>
      <span id="ratioDirectTxt">直连 0 B</span>
    </div>
  </div>

  <div class="card">
    <div class="tabs">
      <button id="tabSession" class="tab active" type="button">本次应用代理排行</button>
      <button id="tabToday" class="tab" type="button">今日应用代理排行</button>
    </div>
    <div id="appList" class="app-list"><div class="empty">加载中...</div></div>
  </div>

  <div id="footerTxt" class="footer">每秒自动刷新 · 点击应用可展开域名代理明细</div>
</div>

<script>
const historyDown = new Array(60).fill(0);
let paused = false;
let activeScope = 'session';
let expandedAppKey = null;
let expandedDomains = [];
let lastData = null;

function fmtBytes(b) {
  const n = Math.max(0, Number(b) || 0);
  if (n >= 1099511627776) return (n / 1099511627776).toFixed(2) + ' TB';
  if (n >= 1073741824) return (n / 1073741824).toFixed(2) + ' GB';
  if (n >= 1048576) return (n / 1048576).toFixed(1) + ' MB';
  if (n >= 1024) return (n / 1024).toFixed(1) + ' KB';
  return n + ' B';
}
function fmtSpeed(b) { return fmtBytes(b) + '/s'; }
function fmtDuration(startedAt) {
  if (!startedAt || startedAt <= 0) return '运行时长 --';
  const sec = Math.max(0, Math.floor((Date.now() - startedAt) / 1000));
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;
  if (h > 0) return '已运行 ' + h + 'h ' + m + 'm';
  if (m > 0) return '已运行 ' + m + 'm ' + s + 's';
  return '已运行 ' + s + 's';
}
function esc(s) {
  return String(s || '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
}

function renderSpark() {
  const maxVal = Math.max(1024 * 64, ...historyDown);
  const w = 300, h = 50;
  const pts = historyDown.map((v, i) => {
    const x = (i / (historyDown.length - 1)) * w;
    const y = h - (v / maxVal) * (h - 4) - 2;
    return [x.toFixed(1), y.toFixed(1)];
  });
  const line = pts.map((p, i) => (i === 0 ? 'M' : 'L') + p[0] + ' ' + p[1]).join(' ');
  const area = line + ' L ' + w + ' ' + h + ' L 0 ' + h + ' Z';
  document.getElementById('sparkLine').setAttribute('d', line);
  document.getElementById('sparkArea').setAttribute('d', area);
}

async function fetchDomains(scope, appKey) {
  try {
    const res = await fetch('/api/domains?scope=' + encodeURIComponent(scope) + '&app=' + encodeURIComponent(appKey), { cache: 'no-store' });
    if (!res.ok) return;
    const d = await res.json();
    if (expandedAppKey === appKey && activeScope === scope) {
      expandedDomains = d.domains || [];
      renderApps();
    }
  } catch (_) {}
}

function renderApps() {
  const listEl = document.getElementById('appList');
  if (!lastData) return;
  const apps = activeScope === 'session' ? (lastData.sessionApps || []) : ((lastData.today && lastData.today.apps) || []);
  if (!apps.length) {
    listEl.innerHTML = '<div class="empty">暂无代理流量记录</div>';
    return;
  }
  const maxTotal = Math.max(1, apps[0].total || 1);
  listEl.innerHTML = apps.map(app => {
    const pct = Math.max(2, Math.round((app.total / maxTotal) * 100));
    const isExp = expandedAppKey === app.appKey;
    let domHtml = '';
    if (isExp) {
      if (!expandedDomains.length) {
        domHtml = '<div class="domains"><div class="dom-tag">暂无域名明细</div></div>';
      } else {
        domHtml = '<div class="domains">' + expandedDomains.map(d =>
          '<div class="dom-row"><div><div class="dom-host">' + esc(d.host) + '</div>' +
          '<div class="dom-tag">' + esc([d.rule, d.node].filter(Boolean).join(' · ')) + '</div></div>' +
          '<div class="dom-val">' + fmtBytes(d.total) + '</div></div>'
        ).join('') + '</div>';
      }
    }
    return '<div class="app-item" data-app="' + esc(app.appKey) + '">' +
      '<div class="app-top"><div class="app-name">' + esc(app.appLabel) + '</div>' +
      '<div class="app-total">' + fmtBytes(app.total) + '</div></div>' +
      '<div class="app-sub"><span>↑ ' + fmtBytes(app.upload) + ' · ↓ ' + fmtBytes(app.download) + '</span><span>' + (isExp ? '收起 ▲' : '域名 ▼') + '</span></div>' +
      '<div class="app-bar"><div class="app-bar-fill" style="width:' + pct + '%"></div></div>' +
      domHtml + '</div>';
  }).join('');
}

document.getElementById('appList').addEventListener('click', e => {
  const item = e.target.closest('.app-item');
  if (!item) return;
  const key = item.getAttribute('data-app');
  if (expandedAppKey === key) {
    expandedAppKey = null;
    expandedDomains = [];
    renderApps();
  } else {
    expandedAppKey = key;
    expandedDomains = [];
    renderApps();
    fetchDomains(activeScope, key);
  }
});

document.getElementById('tabSession').addEventListener('click', () => {
  activeScope = 'session';
  expandedAppKey = null;
  expandedDomains = [];
  document.getElementById('tabSession').classList.add('active');
  document.getElementById('tabToday').classList.remove('active');
  renderApps();
});

document.getElementById('tabToday').addEventListener('click', () => {
  activeScope = 'today';
  expandedAppKey = null;
  expandedDomains = [];
  document.getElementById('tabToday').classList.add('active');
  document.getElementById('tabSession').classList.remove('active');
  renderApps();
});

document.getElementById('pauseBtn').addEventListener('click', () => {
  paused = !paused;
  document.getElementById('pauseBtn').textContent = paused ? '继续' : '暂停';
});

let domainTick = 0;
async function poll() {
  if (paused) return;
  try {
    const res = await fetch('/api/stats', { cache: 'no-store' });
    if (!res.ok) throw new Error('HTTP ' + res.status);
    const data = await res.json();
    lastData = data;

    document.getElementById('statusDot').classList.toggle('offline', !data.running);
    document.getElementById('deviceTitle').textContent = (data.device || 'ClashMeta') + ' 代理监控';
    const subParts = [];
    if (data.node) subParts.push('节点：' + data.node);
    else if (data.profile) subParts.push('配置：' + data.profile);
    if (data.lanIp) subParts.push(data.lanIp + ':' + data.port);
    document.getElementById('nodeSub').textContent = subParts.join(' · ') || '运行中';

    const downNow = (data.live && data.live.proxyDownSpeed) || 0;
    const upNow = (data.live && data.live.proxyUpSpeed) || 0;
    const directDownNow = (data.live && data.live.directDownSpeed) || 0;
    document.getElementById('downSpeed').textContent = fmtSpeed(downNow);
    document.getElementById('upSpeed').textContent = fmtSpeed(upNow);
    document.getElementById('directSpeed').textContent = '直连 ↓ ' + fmtSpeed(directDownNow);

    historyDown.push(downNow);
    if (historyDown.length > 60) historyDown.shift();
    renderSpark();

    const sess = data.session || {};
    document.getElementById('sessionProxy').textContent = fmtBytes(sess.proxyTotal || 0);
    document.getElementById('sessionBreakdown').textContent = '↑ ' + fmtBytes(sess.proxyUp || 0) + ' · ↓ ' + fmtBytes(sess.proxyDown || 0);
    document.getElementById('todayProxy').textContent = fmtBytes((data.today && data.today.proxyTotal) || 0);
    document.getElementById('sessionDuration').textContent = fmtDuration(sess.startedAt);

    const sum = (sess.proxyTotal || 0) + (sess.directTotal || 0);
    const ratio = sum > 0 ? Math.round(((sess.proxyTotal || 0) / sum) * 100) : 0;
    document.getElementById('ratioPct').textContent = '代理 ' + ratio + '%';
    document.getElementById('ratioFill').style.width = ratio + '%';
    document.getElementById('ratioProxyTxt').textContent = '代理 ' + fmtBytes(sess.proxyTotal || 0);
    document.getElementById('ratioDirectTxt').textContent = '直连 ' + fmtBytes(sess.directTotal || 0);

    renderApps();
    domainTick++;
    if (expandedAppKey && domainTick % 3 === 0) {
      fetchDomains(activeScope, expandedAppKey);
    }
    const t = new Date();
    document.getElementById('footerTxt').textContent =
      '更新于 ' + t.toTimeString().slice(0, 8) + ' · 点击应用展开域名代理明细';
  } catch (err) {
    document.getElementById('statusDot').classList.add('offline');
    document.getElementById('footerTxt').textContent = '连接中断，正在重试...';
  }
}

poll();
setInterval(poll, 1000);
</script>
</body>
</html>
        """.trimIndent()
    }
}
