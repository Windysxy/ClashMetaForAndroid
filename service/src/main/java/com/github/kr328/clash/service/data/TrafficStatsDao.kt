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

    @Query("DELETE FROM session_app_proxy_traffic WHERE session_id NOT IN (SELECT id FROM traffic_sessions WHERE active = 1)")
    fun clearInactiveSessionAppTraffic()

    @Query("DELETE FROM traffic_sessions WHERE active = 0")
    fun clearInactiveSessions()

    @Query("DELETE FROM app_proxy_traffic_daily")
    fun clearAppDailyTraffic()
}
