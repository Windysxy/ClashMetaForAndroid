package com.github.kr328.clash.service.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

data class AppProxyTrafficAggregate(
    val appKey: String,
    val appLabel: String,
    val upload: Long,
    val download: Long,
)

data class AppDomainProxyTrafficAggregate(
    val host: String,
    val rule: String,
    val node: String,
    val upload: Long,
    val download: Long,
)

@Dao
interface TrafficStatsDao {
    @Insert
    fun insertSession(session: TrafficSession): Long

    @Query(
        """
        UPDATE traffic_sessions
        SET ended_at = :endedAt,
            active = :active,
            profile_name = :profileName,
            proxy_upload = :proxyUpload,
            proxy_download = :proxyDownload,
            direct_upload = :directUpload,
            direct_download = :directDownload
        WHERE id = :id
        """
    )
    fun updateSession(
        id: Long,
        endedAt: Long,
        active: Boolean,
        profileName: String,
        proxyUpload: Long,
        proxyDownload: Long,
        directUpload: Long,
        directDownload: Long,
    )

    @Query("UPDATE traffic_sessions SET active = 0 WHERE active = 1")
    fun markAllSessionsInactive()

    @Query("SELECT * FROM traffic_sessions ORDER BY started_at DESC LIMIT :limit")
    fun querySessions(limit: Int): List<TrafficSession>

    @Query("SELECT * FROM app_proxy_traffic_daily WHERE date_key = :dateKey AND app_key = :appKey LIMIT 1")
    fun findDaily(dateKey: String, appKey: String): AppProxyTrafficDaily?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertDaily(entry: AppProxyTrafficDaily)

    @Query(
        """
        UPDATE app_proxy_traffic_daily
        SET app_label = :appLabel,
            upload = upload + :uploadDelta,
            download = download + :downloadDelta
        WHERE date_key = :dateKey AND app_key = :appKey
        """
    )
    fun addDailyDelta(
        dateKey: String,
        appKey: String,
        appLabel: String,
        uploadDelta: Long,
        downloadDelta: Long,
    )

    @Transaction
    fun accumulateAppTraffic(
        dateKey: String,
        appKey: String,
        appLabel: String,
        uploadDelta: Long,
        downloadDelta: Long,
    ) {
        if (uploadDelta <= 0L && downloadDelta <= 0L) return
        val existing = findDaily(dateKey, appKey)
        if (existing == null) {
            insertDaily(
                AppProxyTrafficDaily(
                    dateKey = dateKey,
                    appKey = appKey,
                    appLabel = appLabel,
                    upload = uploadDelta.coerceAtLeast(0L),
                    download = downloadDelta.coerceAtLeast(0L),
                )
            )
        } else {
            addDailyDelta(
                dateKey = dateKey,
                appKey = appKey,
                appLabel = appLabel,
                uploadDelta = uploadDelta.coerceAtLeast(0L),
                downloadDelta = downloadDelta.coerceAtLeast(0L),
            )
        }
    }

    @Query(
        """
        SELECT app_key AS appKey,
               MAX(app_label) AS appLabel,
               SUM(upload) AS upload,
               SUM(download) AS download
        FROM app_proxy_traffic_daily
        WHERE date_key LIKE :datePrefix
        GROUP BY app_key
        HAVING (SUM(upload) + SUM(download)) > 0
        ORDER BY (SUM(upload) + SUM(download)) DESC
        """
    )
    fun queryAppTrafficByPrefix(datePrefix: String): List<AppProxyTrafficAggregate>

    @Query("SELECT COALESCE(SUM(upload + download), 0) FROM app_proxy_traffic_daily WHERE date_key = :dateKey")
    fun queryProxyTotalForDate(dateKey: String): Long

    @Query("SELECT * FROM session_app_proxy_traffic WHERE session_id = :sessionId AND app_key = :appKey LIMIT 1")
    fun findSessionApp(sessionId: Long, appKey: String): SessionAppProxyTraffic?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSessionApp(entry: SessionAppProxyTraffic)

    @Query(
        """
        UPDATE session_app_proxy_traffic
        SET app_label = :appLabel,
            upload = upload + :uploadDelta,
            download = download + :downloadDelta
        WHERE session_id = :sessionId AND app_key = :appKey
        """
    )
    fun addSessionAppDelta(
        sessionId: Long,
        appKey: String,
        appLabel: String,
        uploadDelta: Long,
        downloadDelta: Long,
    )

    @Transaction
    fun accumulateSessionAppTraffic(
        sessionId: Long,
        appKey: String,
        appLabel: String,
        uploadDelta: Long,
        downloadDelta: Long,
    ) {
        if (sessionId <= 0L || (uploadDelta <= 0L && downloadDelta <= 0L)) return
        val existing = findSessionApp(sessionId, appKey)
        if (existing == null) {
            insertSessionApp(
                SessionAppProxyTraffic(
                    sessionId = sessionId,
                    appKey = appKey,
                    appLabel = appLabel,
                    upload = uploadDelta.coerceAtLeast(0L),
                    download = downloadDelta.coerceAtLeast(0L),
                )
            )
        } else {
            addSessionAppDelta(
                sessionId = sessionId,
                appKey = appKey,
                appLabel = appLabel,
                uploadDelta = uploadDelta.coerceAtLeast(0L),
                downloadDelta = downloadDelta.coerceAtLeast(0L),
            )
        }
    }

    @Query(
        """
        SELECT app_key AS appKey,
               app_label AS appLabel,
               upload AS upload,
               download AS download
        FROM session_app_proxy_traffic
        WHERE session_id = :sessionId AND (upload + download) > 0
        ORDER BY (upload + download) DESC
        """
    )
    fun querySessionAppTraffic(sessionId: Long): List<AppProxyTrafficAggregate>

    @Query("SELECT * FROM app_domain_proxy_traffic_daily WHERE date_key = :dateKey AND app_key = :appKey AND host = :host LIMIT 1")
    fun findDailyDomain(dateKey: String, appKey: String, host: String): AppDomainProxyTrafficDaily?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertDailyDomain(entry: AppDomainProxyTrafficDaily)

    @Query(
        """
        UPDATE app_domain_proxy_traffic_daily
        SET rule = CASE WHEN :rule != '' THEN :rule ELSE rule END,
            node = CASE WHEN :node != '' THEN :node ELSE node END,
            upload = upload + :uploadDelta,
            download = download + :downloadDelta
        WHERE date_key = :dateKey AND app_key = :appKey AND host = :host
        """
    )
    fun addDailyDomainDelta(
        dateKey: String,
        appKey: String,
        host: String,
        rule: String,
        node: String,
        uploadDelta: Long,
        downloadDelta: Long,
    )

    @Transaction
    fun accumulateAppDomainTraffic(
        dateKey: String,
        appKey: String,
        host: String,
        rule: String,
        node: String,
        uploadDelta: Long,
        downloadDelta: Long,
    ) {
        if (host.isBlank() || (uploadDelta <= 0L && downloadDelta <= 0L)) return
        val existing = findDailyDomain(dateKey, appKey, host)
        if (existing == null) {
            insertDailyDomain(
                AppDomainProxyTrafficDaily(
                    dateKey = dateKey,
                    appKey = appKey,
                    host = host,
                    rule = rule,
                    node = node,
                    upload = uploadDelta.coerceAtLeast(0L),
                    download = downloadDelta.coerceAtLeast(0L),
                )
            )
        } else {
            addDailyDomainDelta(
                dateKey = dateKey,
                appKey = appKey,
                host = host,
                rule = rule,
                node = node,
                uploadDelta = uploadDelta.coerceAtLeast(0L),
                downloadDelta = downloadDelta.coerceAtLeast(0L),
            )
        }
    }

    @Query(
        """
        SELECT host AS host,
               MAX(rule) AS rule,
               MAX(node) AS node,
               SUM(upload) AS upload,
               SUM(download) AS download
        FROM app_domain_proxy_traffic_daily
        WHERE date_key LIKE :datePrefix AND app_key = :appKey
        GROUP BY host
        HAVING (SUM(upload) + SUM(download)) > 0
        ORDER BY (SUM(upload) + SUM(download)) DESC
        LIMIT 300
        """
    )
    fun queryAppDomainTrafficByPrefix(datePrefix: String, appKey: String): List<AppDomainProxyTrafficAggregate>

    @Query("SELECT * FROM session_app_domain_proxy_traffic WHERE session_id = :sessionId AND app_key = :appKey AND host = :host LIMIT 1")
    fun findSessionAppDomain(sessionId: Long, appKey: String, host: String): SessionAppDomainProxyTraffic?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSessionAppDomain(entry: SessionAppDomainProxyTraffic)

    @Query(
        """
        UPDATE session_app_domain_proxy_traffic
        SET rule = CASE WHEN :rule != '' THEN :rule ELSE rule END,
            node = CASE WHEN :node != '' THEN :node ELSE node END,
            upload = upload + :uploadDelta,
            download = download + :downloadDelta
        WHERE session_id = :sessionId AND app_key = :appKey AND host = :host
        """
    )
    fun addSessionAppDomainDelta(
        sessionId: Long,
        appKey: String,
        host: String,
        rule: String,
        node: String,
        uploadDelta: Long,
        downloadDelta: Long,
    )

    @Transaction
    fun accumulateSessionAppDomainTraffic(
        sessionId: Long,
        appKey: String,
        host: String,
        rule: String,
        node: String,
        uploadDelta: Long,
        downloadDelta: Long,
    ) {
        if (sessionId <= 0L || host.isBlank() || (uploadDelta <= 0L && downloadDelta <= 0L)) return
        val existing = findSessionAppDomain(sessionId, appKey, host)
        if (existing == null) {
            insertSessionAppDomain(
                SessionAppDomainProxyTraffic(
                    sessionId = sessionId,
                    appKey = appKey,
                    host = host,
                    rule = rule,
                    node = node,
                    upload = uploadDelta.coerceAtLeast(0L),
                    download = downloadDelta.coerceAtLeast(0L),
                )
            )
        } else {
            addSessionAppDomainDelta(
                sessionId = sessionId,
                appKey = appKey,
                host = host,
                rule = rule,
                node = node,
                uploadDelta = uploadDelta.coerceAtLeast(0L),
                downloadDelta = downloadDelta.coerceAtLeast(0L),
            )
        }
    }

    @Query(
        """
        SELECT host AS host,
               rule AS rule,
               node AS node,
               upload AS upload,
               download AS download
        FROM session_app_domain_proxy_traffic
        WHERE session_id = :sessionId AND app_key = :appKey AND (upload + download) > 0
        ORDER BY (upload + download) DESC
        LIMIT 300
        """
    )
    fun querySessionAppDomainTraffic(sessionId: Long, appKey: String): List<AppDomainProxyTrafficAggregate>

    @Query("DELETE FROM app_domain_proxy_traffic_daily WHERE date_key < :cutoffDateKey")
    fun pruneAppDomainDailyTrafficBefore(cutoffDateKey: String)

    @Query("DELETE FROM session_app_domain_proxy_traffic WHERE session_id NOT IN (SELECT id FROM traffic_sessions WHERE active = 1)")
    fun clearInactiveSessionAppDomainTraffic()

    @Query("DELETE FROM app_domain_proxy_traffic_daily")
    fun clearAppDomainDailyTraffic()

    @Query("DELETE FROM session_app_proxy_traffic WHERE session_id NOT IN (SELECT id FROM traffic_sessions WHERE active = 1)")
    fun clearInactiveSessionAppTraffic()

    @Query("DELETE FROM traffic_sessions WHERE active = 0")
    fun clearInactiveSessions()

    @Query("DELETE FROM app_proxy_traffic_daily")
    fun clearAppDailyTraffic()
}
