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

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `session_app_proxy_traffic` (
                `session_id` INTEGER NOT NULL,
                `app_key` TEXT NOT NULL,
                `app_label` TEXT NOT NULL,
                `upload` INTEGER NOT NULL,
                `download` INTEGER NOT NULL,
                PRIMARY KEY(`session_id`, `app_key`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_session_app_proxy_traffic_session_id` ON `session_app_proxy_traffic` (`session_id`)"
        )
    }
}

private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `app_domain_proxy_traffic_daily` (
                `date_key` TEXT NOT NULL,
                `app_key` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `rule` TEXT NOT NULL,
                `node` TEXT NOT NULL,
                `upload` INTEGER NOT NULL,
                `download` INTEGER NOT NULL,
                PRIMARY KEY(`date_key`, `app_key`, `host`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_app_domain_proxy_traffic_daily_date_key_app_key` ON `app_domain_proxy_traffic_daily` (`date_key`, `app_key`)"
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `session_app_domain_proxy_traffic` (
                `session_id` INTEGER NOT NULL,
                `app_key` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `rule` TEXT NOT NULL,
                `node` TEXT NOT NULL,
                `upload` INTEGER NOT NULL,
                `download` INTEGER NOT NULL,
                PRIMARY KEY(`session_id`, `app_key`, `host`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_session_app_domain_proxy_traffic_session_id_app_key` ON `session_app_domain_proxy_traffic` (`session_id`, `app_key`)"
        )
    }
}

val MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
)

val LEGACY_MIGRATION = ::migrationFromLegacy
