package com.github.kr328.clash.remote

import android.content.Context
import android.net.Uri
import com.github.kr328.clash.common.constants.Authorities
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.StatusProvider

class StatusClient(private val context: Context) {
    private val uri: Uri
        get() {
            return Uri.Builder()
                .scheme("content")
                .authority(Authorities.STATUS_PROVIDER)
                .build()
        }

    fun currentProfile(): String? {
        return try {
            val result = context.contentResolver.call(
                uri,
                StatusProvider.METHOD_CURRENT_PROFILE,
                null,
                null
            )

            result?.getString("name")
        } catch (e: Exception) {
            Log.w("Query current profile: $e", e)

            null
        }
    }

    fun hasActiveProfile(): Boolean {
        return try {
            val result = context.contentResolver.call(
                uri,
                StatusProvider.METHOD_HAS_ACTIVE_PROFILE,
                null,
                null
            )

            result?.getBoolean("active", false) ?: false
        } catch (e: Exception) {
            Log.w("Query active profile: $e", e)

            false
        }
    }

    fun todayProxyTotal(): Long {
        return try {
            val result = context.contentResolver.call(
                uri,
                StatusProvider.METHOD_TODAY_PROXY_TOTAL,
                null,
                null
            )

            result?.getLong("total", 0L) ?: 0L
        } catch (e: Exception) {
            Log.w("Query today proxy total: $e", e)

            0L
        }
    }
}