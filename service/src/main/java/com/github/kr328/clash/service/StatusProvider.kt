package com.github.kr328.clash.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.github.kr328.clash.common.Global
import com.github.kr328.clash.service.data.ImportedDao
import com.github.kr328.clash.service.data.TrafficStatsDao
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StatusProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        return when (method) {
            METHOD_CURRENT_PROFILE -> {
                return if (serviceRunning)
                    Bundle().apply {
                        putString("name", currentProfile)
                    }
                else
                    null
            }
            METHOD_HAS_ACTIVE_PROFILE -> {
                val ctx = context ?: Global.application
                val hasActive = runCatching {
                    val activeUuid = ServiceStore(ctx).activeProfile
                    if (activeUuid != null) {
                        runBlocking(Dispatchers.IO) {
                            ImportedDao().exists(activeUuid)
                        }
                    } else {
                        false
                    }
                }.getOrDefault(false)
                Bundle().apply {
                    putBoolean("active", hasActive)
                }
            }
            METHOD_TODAY_PROXY_TOTAL -> {
                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val total = runCatching {
                    runBlocking(Dispatchers.IO) {
                        TrafficStatsDao().queryProxyTotalForDate(today)
                    }
                }.getOrDefault(0L)
                Bundle().apply {
                    putLong("total", total)
                }
            }
            else -> super.call(method, arg, extras)
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw IllegalArgumentException("Stub!")
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        throw IllegalArgumentException("Stub!")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        throw IllegalArgumentException("Stub!")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw IllegalArgumentException("Stub!")
    }

    override fun getType(uri: Uri): String? {
        throw IllegalArgumentException("Stub!")
    }

    override fun onCreate(): Boolean {
        return true
    }

    companion object {
        const val METHOD_CURRENT_PROFILE = "currentProfile"
        const val METHOD_HAS_ACTIVE_PROFILE = "hasActiveProfile"
        const val METHOD_TODAY_PROXY_TOTAL = "todayProxyTotal"

        private const val CLASH_SERVICE_RUNNING_FILE = "service_running.lock"

        var serviceRunning: Boolean = false
            set(value) {
                field = value

                shouldStartClashOnBoot = value
            }
        var shouldStartClashOnBoot: Boolean
            get() = Global.application.filesDir.resolve(CLASH_SERVICE_RUNNING_FILE).exists()
            set(value) {
                Global.application.filesDir.resolve(CLASH_SERVICE_RUNNING_FILE).apply {
                    if (value)
                        createNewFile()
                    else
                        delete()
                }
            }
        var currentProfile: String? = null
    }
}