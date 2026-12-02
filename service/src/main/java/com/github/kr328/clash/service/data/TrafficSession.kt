package com.github.kr328.clash.service.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "traffic_sessions",
    indices = [Index(value = ["started_at"])],
)
data class TrafficSession(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "started_at")
    val startedAt: Long,
    @ColumnInfo(name = "ended_at")
    val endedAt: Long,
    @ColumnInfo(name = "active")
    val active: Boolean,
    @ColumnInfo(name = "profile_name")
    val profileName: String,
    @ColumnInfo(name = "proxy_upload")
    val proxyUpload: Long,
    @ColumnInfo(name = "proxy_download")
    val proxyDownload: Long,
    @ColumnInfo(name = "direct_upload")
    val directUpload: Long,
    @ColumnInfo(name = "direct_download")
    val directDownload: Long,
)
