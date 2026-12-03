package com.github.kr328.clash.service.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "session_app_domain_proxy_traffic",
    primaryKeys = ["session_id", "app_key", "host"],
    indices = [Index(value = ["session_id", "app_key"])],
)
data class SessionAppDomainProxyTraffic(
    @ColumnInfo(name = "session_id")
    val sessionId: Long,
    @ColumnInfo(name = "app_key")
    val appKey: String,
    @ColumnInfo(name = "host")
    val host: String,
    @ColumnInfo(name = "rule")
    val rule: String,
    @ColumnInfo(name = "node")
    val node: String,
    @ColumnInfo(name = "upload")
    val upload: Long,
    @ColumnInfo(name = "download")
    val download: Long,
)
