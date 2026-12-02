package com.github.kr328.clash.service.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "session_app_proxy_traffic",
    primaryKeys = ["session_id", "app_key"],
    indices = [Index(value = ["session_id"])],
)
data class SessionAppProxyTraffic(
    @ColumnInfo(name = "session_id")
    val sessionId: Long,
    @ColumnInfo(name = "app_key")
    val appKey: String,
    @ColumnInfo(name = "app_label")
    val appLabel: String,
    @ColumnInfo(name = "upload")
    val upload: Long,
    @ColumnInfo(name = "download")
    val download: Long,
)
