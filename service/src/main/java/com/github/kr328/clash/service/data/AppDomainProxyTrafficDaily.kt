package com.github.kr328.clash.service.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "app_domain_proxy_traffic_daily",
    primaryKeys = ["date_key", "app_key", "host"],
    indices = [Index(value = ["date_key", "app_key"])],
)
data class AppDomainProxyTrafficDaily(
    @ColumnInfo(name = "date_key")
    val dateKey: String,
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
