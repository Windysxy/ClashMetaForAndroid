package com.github.kr328.clash.core.model

import kotlinx.serialization.Serializable

@Serializable
data class SplitTrafficSnapshot(
    val proxyUpNow: Long = 0L,
    val proxyDownNow: Long = 0L,
    val directUpNow: Long = 0L,
    val directDownNow: Long = 0L,
    val proxyUpTotal: Long = 0L,
    val proxyDownTotal: Long = 0L,
    val directUpTotal: Long = 0L,
    val directDownTotal: Long = 0L,
) {
    val proxyTotal: Long
        get() = proxyUpTotal + proxyDownTotal

    val directTotal: Long
        get() = directUpTotal + directDownTotal
}

@Serializable
data class UidTrafficDelta(
    val uid: Int,
    val host: String = "",
    val rule: String = "",
    val node: String = "",
    val upload: Long,
    val download: Long,
)
