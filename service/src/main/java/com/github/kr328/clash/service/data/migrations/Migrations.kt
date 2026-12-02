package com.github.kr328.clash.service.data.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE imported ADD COLUMN ageSecretKey TEXT")
        database.execSQL("ALTER TABLE pending ADD COLUMN ageSecretKey TEXT")
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `traffic_sessions` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `started_at` INTEGER NOT NULL,
                `ended_at` INTEGER NOT NULL,
                `active` INTEGER NOT NULL,
                `profile_name` TEXT NOT NULL,
                `proxy_upload` INTEGER NOT NULL,
                `proxy_download` INTEGER NOT NULL,
                `direct_upload` INTEGER NOT NULL,
                `direct_download` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_traffic_sessions_started_at` ON `traffic_sessions` (`started_at`)"
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `app_proxy_traffic_daily` (
                `date_key` TEXT NOT NULL,
                `app_key` TEXT NOT NULL,
                `app_label` TEXT NOT NULL,
                `upload` INTEGER NOT NULL,
                `download` INTEGER NOT NULL,
                PRIMARY KEY(`date_key`, `app_key`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_app_proxy_traffic_daily_date_key` ON `app_proxy_traffic_daily` (`date_key`)"
        )
    }
}

val MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
)

val LEGACY_MIGRATION = ::migrationFromLegacy
