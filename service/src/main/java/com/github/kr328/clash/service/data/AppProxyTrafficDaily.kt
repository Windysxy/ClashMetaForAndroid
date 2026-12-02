package com.github.kr328.clash.service.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "app_proxy_traffic_daily",
    primaryKeys = ["date_key", "app_key"],
    indices = [Index(value = ["date_key"])],
)
data class AppProxyTrafficDaily(
    @ColumnInfo(name = "date_key")
    val dateKey: String,
    @ColumnInfo(name = "app_key")
    val appKey: String,
    @ColumnInfo(name = "app_label")
    val appLabel: String,
    @ColumnInfo(name = "upload")
    val upload: Long,
    @ColumnInfo(name = "download")
    val download: Long,
)
