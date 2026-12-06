package com.github.kr328.clash.service.vps

import org.json.JSONArray
import org.json.JSONObject

data class VpsAccountConfig(
    val id: String,
    val label: String,
    val veid: String,
    val apiKey: String,
) {
    fun displayName(fallbackHostname: String? = null): String {
        return label.trim().ifEmpty {
            fallbackHostname?.trim().orEmpty().ifEmpty { "VEID $veid" }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("veid", veid)
        put("apiKey", apiKey)
    }

    companion object {
        fun fromJson(obj: JSONObject): VpsAccountConfig? {
            val id = obj.optString("id").trim()
            val veid = obj.optString("veid").trim()
            val apiKey = obj.optString("apiKey").trim()
            if (id.isEmpty() || veid.isEmpty() || apiKey.isEmpty()) return null
            return VpsAccountConfig(
                id = id,
                label = obj.optString("label").trim(),
                veid = veid,
                apiKey = apiKey,
            )
        }
    }
}

data class VpsStatusSnapshot(
    val accountId: String,
    val fetchedAtMs: Long,
    val isLive: Boolean,
    val vmType: String,
    val hostname: String,
    val nodeAlias: String,
    val nodeLocation: String,
    val plan: String,
    val os: String,
    val ipAddresses: List<String>,
    val usedBytes: Long,
    val totalBytes: Long,
    val multiplier: Double,
    val nextResetEpochSec: Long,
    val planRamBytes: Long,
    val memAvailableBytes: Long?,
    val planSwapBytes: Long,
    val swapTotalBytes: Long?,
    val swapAvailableBytes: Long?,
    val planDiskBytes: Long,
    val usedDiskBytes: Long?,
    val diskQuotaBytes: Long?,
    val veStatus: String?,
    val loadAverage: String?,
    val sshPort: Int?,
    val isCpuThrottled: Boolean,
    val isDiskThrottled: Boolean,
    val suspended: Boolean,
    val policyViolation: Boolean,
    val nullroutedIps: List<String>,
    val totalAbusePoints: Int,
    val maxAbusePoints: Int,
) {
    val remainingBytes: Long
        get() = (totalBytes - usedBytes).coerceAtLeast(0L)

    val usagePercent: Double
        get() = if (totalBytes > 0L) {
            (usedBytes.toDouble() * 100.0 / totalBytes.toDouble()).coerceIn(0.0, 100.0)
        } else {
            0.0
        }

    val effectiveDiskTotalBytes: Long
        get() = diskQuotaBytes?.takeIf { it > 0L } ?: planDiskBytes

    val memUsedBytes: Long?
        get() {
            val avail = memAvailableBytes ?: return null
            if (planRamBytes <= 0L) return null
            return (planRamBytes - avail).coerceAtLeast(0L)
        }

    val swapUsedBytes: Long?
        get() {
            val total = swapTotalBytes?.takeIf { it > 0L } ?: planSwapBytes.takeIf { it > 0L } ?: return null
            val avail = swapAvailableBytes ?: return null
            return (total - avail).coerceAtLeast(0L)
        }

    val hasAnyAlert: Boolean
        get() = suspended || policyViolation || nullroutedIps.isNotEmpty() || isCpuThrottled || isDiskThrottled

    fun toJson(): JSONObject = JSONObject().apply {
        put("accountId", accountId)
        put("fetchedAtMs", fetchedAtMs)
        put("isLive", isLive)
        put("vmType", vmType)
        put("hostname", hostname)
        put("nodeAlias", nodeAlias)
        put("nodeLocation", nodeLocation)
        put("plan", plan)
        put("os", os)
        put("ipAddresses", JSONArray(ipAddresses))
        put("usedBytes", usedBytes)
        put("totalBytes", totalBytes)
        put("multiplier", multiplier)
        put("nextResetEpochSec", nextResetEpochSec)
        put("planRamBytes", planRamBytes)
        if (memAvailableBytes != null) put("memAvailableBytes", memAvailableBytes)
        put("planSwapBytes", planSwapBytes)
        if (swapTotalBytes != null) put("swapTotalBytes", swapTotalBytes)
        if (swapAvailableBytes != null) put("swapAvailableBytes", swapAvailableBytes)
        put("planDiskBytes", planDiskBytes)
        if (usedDiskBytes != null) put("usedDiskBytes", usedDiskBytes)
        if (diskQuotaBytes != null) put("diskQuotaBytes", diskQuotaBytes)
        if (veStatus != null) put("veStatus", veStatus)
        if (loadAverage != null) put("loadAverage", loadAverage)
        if (sshPort != null) put("sshPort", sshPort)
        put("isCpuThrottled", isCpuThrottled)
        put("isDiskThrottled", isDiskThrottled)
        put("suspended", suspended)
        put("policyViolation", policyViolation)
        put("nullroutedIps", JSONArray(nullroutedIps))
        put("totalAbusePoints", totalAbusePoints)
        put("maxAbusePoints", maxAbusePoints)
    }

    companion object {
        fun fromJson(obj: JSONObject): VpsStatusSnapshot? {
            val accountId = obj.optString("accountId").trim()
            if (accountId.isEmpty()) return null
            return VpsStatusSnapshot(
                accountId = accountId,
                fetchedAtMs = obj.optLong("fetchedAtMs", 0L),
                isLive = obj.optBoolean("isLive", false),
                vmType = obj.optString("vmType"),
                hostname = obj.optString("hostname"),
                nodeAlias = obj.optString("nodeAlias"),
                nodeLocation = obj.optString("nodeLocation"),
                plan = obj.optString("plan"),
                os = obj.optString("os"),
                ipAddresses = obj.optJSONArray("ipAddresses").toStringList(),
                usedBytes = obj.optLong("usedBytes", 0L),
                totalBytes = obj.optLong("totalBytes", 0L),
                multiplier = obj.optDouble("multiplier", 1.0).takeIf { it > 0.0 } ?: 1.0,
                nextResetEpochSec = obj.optLong("nextResetEpochSec", 0L),
                planRamBytes = obj.optLong("planRamBytes", 0L),
                memAvailableBytes = obj.optNullableLong("memAvailableBytes"),
                planSwapBytes = obj.optLong("planSwapBytes", 0L),
                swapTotalBytes = obj.optNullableLong("swapTotalBytes"),
                swapAvailableBytes = obj.optNullableLong("swapAvailableBytes"),
                planDiskBytes = obj.optLong("planDiskBytes", 0L),
                usedDiskBytes = obj.optNullableLong("usedDiskBytes"),
                diskQuotaBytes = obj.optNullableLong("diskQuotaBytes"),
                veStatus = obj.optNullableString("veStatus"),
                loadAverage = obj.optNullableString("loadAverage"),
                sshPort = obj.optNullableInt("sshPort"),
                isCpuThrottled = obj.optBoolean("isCpuThrottled", false),
                isDiskThrottled = obj.optBoolean("isDiskThrottled", false),
                suspended = obj.optBoolean("suspended", false),
                policyViolation = obj.optBoolean("policyViolation", false),
                nullroutedIps = obj.optJSONArray("nullroutedIps").toStringList(),
                totalAbusePoints = obj.optInt("totalAbusePoints", 0),
                maxAbusePoints = obj.optInt("maxAbusePoints", 0),
            )
        }
    }
}

data class VpsUsagePoint(
    val timestampSec: Long,
    val cpuUsage: Int,
    val networkInBytes: Long,
    val networkOutBytes: Long,
    val diskReadBytes: Long,
    val diskWriteBytes: Long,
) {
    val totalNetworkBytes: Long
        get() = networkInBytes + networkOutBytes
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        val v = optString(i).trim()
        if (v.isNotEmpty()) out.add(v)
    }
    return out
}

private fun JSONObject.optNullableLong(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

private fun JSONObject.optNullableInt(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.optNullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null
