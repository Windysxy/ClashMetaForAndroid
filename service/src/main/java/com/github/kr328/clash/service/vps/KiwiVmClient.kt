package com.github.kr328.clash.service.vps

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToLong

object KiwiVmClient {
    private const val API_BASE = "https://api.64clouds.com/v1"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val FAST_READ_TIMEOUT_MS = 12_000
    private const val LIVE_READ_TIMEOUT_MS = 22_000

    fun fetchServiceInfo(account: VpsAccountConfig): VpsStatusSnapshot {
        val json = postApi("getServiceInfo", account, FAST_READ_TIMEOUT_MS)
        return parseServiceInfo(account.id, json, isLive = false)
    }

    fun fetchLiveServiceInfo(account: VpsAccountConfig): VpsStatusSnapshot {
        val json = postApi("getLiveServiceInfo", account, LIVE_READ_TIMEOUT_MS)
        return parseServiceInfo(account.id, json, isLive = true)
    }

    fun fetchRawUsageStats(account: VpsAccountConfig): List<VpsUsagePoint> {
        val json = postApi("getRawUsageStats", account, LIVE_READ_TIMEOUT_MS)
        val arr = json.optJSONArray("data") ?: return emptyList()
        val points = ArrayList<VpsUsagePoint>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            val ts = row.optLong("timestamp", 0L)
            if (ts <= 0L) continue
            points.add(
                VpsUsagePoint(
                    timestampSec = ts,
                    cpuUsage = row.optInt("cpu_usage", 0).coerceIn(0, 100),
                    networkInBytes = row.optLong("network_in_bytes", 0L).coerceAtLeast(0L),
                    networkOutBytes = row.optLong("network_out_bytes", 0L).coerceAtLeast(0L),
                    diskReadBytes = row.optLong("disk_read_bytes", 0L).coerceAtLeast(0L),
                    diskWriteBytes = row.optLong("disk_write_bytes", 0L).coerceAtLeast(0L),
                )
            )
        }
        points.sortBy { it.timestampSec }
        return points
    }

    private fun postApi(
        endpoint: String,
        account: VpsAccountConfig,
        readTimeoutMs: Int,
    ): JSONObject {
        val url = URL("$API_BASE/$endpoint")
        val formBody = buildString {
            append("veid=")
            append(URLEncoder.encode(account.veid.trim(), "UTF-8"))
            append("&api_key=")
            append(URLEncoder.encode(account.apiKey.trim(), "UTF-8"))
        }.toByteArray(Charsets.UTF_8)

        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ClashMetaForAndroid/VpsMonitor")
        }

        try {
            conn.outputStream.use { os ->
                os.write(formBody)
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bodyText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                throw IOException("HTTP $code${if (bodyText.isNotBlank()) ": ${bodyText.take(180)}" else ""}")
            }

            val json = runCatching { JSONObject(bodyText) }.getOrElse {
                throw IOException("KiwiVM 返回数据格式异常")
            }

            val errorCode = json.optInt("error", -1)
            if (errorCode != 0) {
                val msg = json.optString("message").trim()
                throw IOException(
                    if (msg.isNotEmpty()) "KiwiVM API 错误 ($errorCode): $msg"
                    else "KiwiVM API 错误 ($errorCode)"
                )
            }

            return json
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseServiceInfo(
        accountId: String,
        json: JSONObject,
        isLive: Boolean,
    ): VpsStatusSnapshot {
        val multiplier = json.optDouble("monthly_data_multiplier", 1.0)
            .takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 } ?: 1.0
        val rawUsed = json.optLong("data_counter", 0L).coerceAtLeast(0L)
        val rawTotal = json.optLong("plan_monthly_data", 0L).coerceAtLeast(0L)
        val usedBytes = (rawUsed.toDouble() * multiplier).roundToLong().coerceAtLeast(0L)
        val totalBytes = (rawTotal.toDouble() * multiplier).roundToLong().coerceAtLeast(0L)

        val vmType = json.optString("vm_type").trim().lowercase()
        val planRamBytes = json.optLong("plan_ram", 0L).coerceAtLeast(0L)
        val planSwapBytes = json.optLong("plan_swap", 0L).coerceAtLeast(0L)
        val planDiskBytes = json.optLong("plan_disk", 0L).coerceAtLeast(0L)

        var veStatus = json.optString("ve_status").trim().takeIf { it.isNotEmpty() }
        var loadAverage = json.optString("load_average").trim().takeIf { it.isNotEmpty() }
        var memAvailBytes = json.optPositiveLongOrNull("mem_available_kb")?.let { it * 1024L }
        var swapTotalBytes = json.optPositiveLongOrNull("swap_total_kb")?.let { it * 1024L }
        var swapAvailBytes = json.optNonNegativeLongOrNull("swap_available_kb")?.let { it * 1024L }
        var usedDiskBytes = json.optNonNegativeLongOrNull("ve_used_disk_space_b")
        var diskQuotaBytes = json.optDouble("ve_disk_quota_gb", -1.0)
            .takeIf { !it.isNaN() && it > 0.0 }
            ?.let { (it * 1024.0 * 1024.0 * 1024.0).roundToLong() }

        // OpenVZ fallback if present
        val vzStatus = json.optJSONObject("vz_status")
        if (vzStatus != null) {
            if (veStatus == null) {
                veStatus = vzStatus.optString("status").trim().takeIf { it.isNotEmpty() }
            }
            if (loadAverage == null) {
                loadAverage = vzStatus.optString("load_average").trim().takeIf { it.isNotEmpty() }
            }
        }
        val vzQuota = json.optJSONObject("vz_quota")
        if (vzQuota != null) {
            if (usedDiskBytes == null) {
                usedDiskBytes = vzQuota.optNonNegativeLongOrNull("occupied_kb")?.let { it * 1024L }
            }
            if (diskQuotaBytes == null) {
                diskQuotaBytes = vzQuota.optPositiveLongOrNull("softlimit_kb")?.let { it * 1024L }
            }
        }

        val liveHostname = json.optString("live_hostname").trim()
        val hostname = liveHostname.ifEmpty { json.optString("hostname").trim() }
        val sshPort = json.optInt("ssh_port", 0).takeIf { it > 0 }

        val ipList = ArrayList<String>()
        val ipsArr = json.optJSONArray("ip_addresses")
        if (ipsArr != null) {
            for (i in 0 until ipsArr.length()) {
                val ip = ipsArr.optString(i).trim()
                if (ip.isNotEmpty()) ipList.add(ip)
            }
        }

        val nullroutedIps = ArrayList<String>()
        val nullroutesObj = json.optJSONObject("ip_nullroutes")
        if (nullroutesObj != null) {
            val keys = nullroutesObj.keys()
            while (keys.hasNext()) {
                val ip = keys.next().trim()
                if (ip.isNotEmpty()) nullroutedIps.add(ip)
            }
        } else {
            val nullroutesArr = json.optJSONArray("ip_nullroutes")
            if (nullroutesArr != null) {
                for (i in 0 until nullroutesArr.length()) {
                    val ip = nullroutesArr.optString(i).trim()
                    if (ip.isNotEmpty()) nullroutedIps.add(ip)
                }
            }
        }

        return VpsStatusSnapshot(
            accountId = accountId,
            fetchedAtMs = System.currentTimeMillis(),
            isLive = isLive,
            vmType = vmType.ifEmpty { "kvm" },
            hostname = hostname,
            nodeAlias = json.optString("node_alias").trim(),
            nodeLocation = json.optString("node_location").trim(),
            plan = json.optString("plan").trim(),
            os = json.optString("os").trim(),
            ipAddresses = ipList,
            usedBytes = usedBytes,
            totalBytes = totalBytes,
            multiplier = multiplier,
            nextResetEpochSec = json.optLong("data_next_reset", 0L).coerceAtLeast(0L),
            planRamBytes = planRamBytes,
            memAvailableBytes = memAvailBytes,
            planSwapBytes = planSwapBytes,
            swapTotalBytes = swapTotalBytes,
            swapAvailableBytes = swapAvailBytes,
            planDiskBytes = planDiskBytes,
            usedDiskBytes = usedDiskBytes,
            diskQuotaBytes = diskQuotaBytes,
            veStatus = veStatus,
            loadAverage = loadAverage,
            sshPort = sshPort,
            isCpuThrottled = json.optBoolFlexible("is_cpu_throttled"),
            isDiskThrottled = json.optBoolFlexible("is_disk_throttled"),
            suspended = json.optBoolFlexible("suspended"),
            policyViolation = json.optBoolFlexible("policy_violation"),
            nullroutedIps = nullroutedIps,
            totalAbusePoints = json.optInt("total_abuse_points", 0),
            maxAbusePoints = json.optInt("max_abuse_points", 0),
        )
    }

    private fun JSONObject.optBoolFlexible(key: String): Boolean {
        if (!has(key) || isNull(key)) return false
        return when (val v = opt(key)) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            else -> false
        }
    }

    private fun JSONObject.optPositiveLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        val v = optLong(key, -1L)
        return if (v > 0L) v else null
    }

    private fun JSONObject.optNonNegativeLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        val v = optLong(key, -1L)
        return if (v >= 0L) v else null
    }
}
