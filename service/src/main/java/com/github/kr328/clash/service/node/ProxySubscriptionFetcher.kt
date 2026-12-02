package com.github.kr328.clash.service.node

import com.github.kr328.clash.service.model.ProxyNode
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object ProxySubscriptionFetcher {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_REDIRECTS = 5

    private val userAgents = listOf(
        "ClashMetaForAndroid/2.11.37",
        "Shadowrocket/2000",
    )

    fun fetchNodes(url: String): List<ProxyNode> {
        var lastError: Exception? = null

        for (ua in userAgents) {
            try {
                val body = downloadText(url, ua)
                val parsed = ProxyNodeUriParser.parseSubscriptionContent(body, sourceUrl = url)
                if (parsed.isNotEmpty()) {
                    return parsed
                }
            } catch (e: Exception) {
                lastError = e
                // If network/connection itself failed, no need to retry another UA
                if (e is IOException && e.message?.startsWith("HTTP ") != true) {
                    throw e
                }
            }
        }

        if (lastError != null) {
            throw lastError
        }
        throw IOException("订阅响应中未解析到有效节点（支持 Clash YAML、Base64 及常见节点链接）")
    }

    private fun downloadText(initialUrl: String, userAgent: String): String {
        var currentUrl = initialUrl.trim()
        var redirects = 0

        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "*/*")
            }

            try {
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IOException("HTTP $code redirect missing Location header")
                    if (++redirects > MAX_REDIRECTS) {
                        throw IOException("Too many redirects ($MAX_REDIRECTS)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }

                if (code !in 200..299) {
                    val errText = runCatching {
                        conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()?.take(200).orEmpty()
                    throw IOException("HTTP $code${if (errText.isNotBlank()) ": $errText" else ""}")
                }

                return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
