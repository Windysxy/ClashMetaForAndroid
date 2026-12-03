package com.github.kr328.clash.service.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

object TrafficAppKeys {
    const val SYSTEM = "__system__"
    const val UNKNOWN = "__unknown__"
}

@Serializable
data class TrafficSessionRecord(
    val id: Long,
    val startedAt: Long,
    val endedAt: Long,
    val active: Boolean,
    val profileName: String,
    val proxyUpload: Long,
    val proxyDownload: Long,
    val directUpload: Long,
    val directDownload: Long,
) {
    val proxyTotal: Long
        get() = proxyUpload + proxyDownload

    val directTotal: Long
        get() = directUpload + directDownload

    val grandTotal: Long
        get() = proxyTotal + directTotal
}

@Serializable
data class AppProxyTrafficRecord(
    val appKey: String,
    val appLabel: String,
    val upload: Long,
    val download: Long,
) {
    val total: Long
        get() = upload + download
}

@Serializable
data class AppDomainProxyTrafficRecord(
    val host: String,
    val rule: String = "",
    val node: String = "",
    val upload: Long,
    val download: Long,
) {
    val total: Long
        get() = upload + download
}

object TrafficStatsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeSessions(items: List<TrafficSessionRecord>): String =
        json.encodeToString(ListSerializer(TrafficSessionRecord.serializer()), items)

    fun decodeSessions(raw: String): List<TrafficSessionRecord> =
        runCatching {
            json.decodeFromString(ListSerializer(TrafficSessionRecord.serializer()), raw)
        }.getOrDefault(emptyList())

    fun encodeAppTraffic(items: List<AppProxyTrafficRecord>): String =
        json.encodeToString(ListSerializer(AppProxyTrafficRecord.serializer()), items)

    fun decodeAppTraffic(raw: String): List<AppProxyTrafficRecord> =
        runCatching {
            json.decodeFromString(ListSerializer(AppProxyTrafficRecord.serializer()), raw)
        }.getOrDefault(emptyList())

    fun encodeDomainTraffic(items: List<AppDomainProxyTrafficRecord>): String =
        json.encodeToString(ListSerializer(AppDomainProxyTrafficRecord.serializer()), items)

    fun decodeDomainTraffic(raw: String): List<AppDomainProxyTrafficRecord> =
        runCatching {
            json.decodeFromString(ListSerializer(AppDomainProxyTrafficRecord.serializer()), raw)
        }.getOrDefault(emptyList())
}
