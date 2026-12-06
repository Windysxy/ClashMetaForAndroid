package com.github.kr328.clash.service.vps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class KiwiVmConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREF_NAME,
        Context.MODE_PRIVATE,
    )

    fun loadAccounts(): List<VpsAccountConfig> {
        val raw = prefs.getString(KEY_ACCOUNTS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<VpsAccountConfig>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i)?.let { VpsAccountConfig.fromJson(it) }
                if (item != null) list.add(item)
            }
            list
        }.getOrDefault(emptyList())
    }

    fun saveAccounts(accounts: List<VpsAccountConfig>) {
        val arr = JSONArray()
        accounts.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    fun upsertAccount(
        existingId: String?,
        label: String,
        veid: String,
        apiKey: String,
    ): VpsAccountConfig {
        val cleanVeid = veid.trim()
        val cleanKey = apiKey.trim()
        val cleanLabel = label.trim()
        val current = loadAccounts().toMutableList()
        val existingIdx = when {
            !existingId.isNullOrBlank() -> current.indexOfFirst { it.id == existingId }
            else -> current.indexOfFirst { it.veid == cleanVeid }
        }

        val saved = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            val effectiveKey = cleanKey.ifEmpty { prev.apiKey }
            val updated = prev.copy(
                label = cleanLabel,
                veid = cleanVeid,
                apiKey = effectiveKey,
            )
            current[existingIdx] = updated
            updated
        } else {
            val created = VpsAccountConfig(
                id = UUID.randomUUID().toString(),
                label = cleanLabel,
                veid = cleanVeid,
                apiKey = cleanKey,
            )
            current.add(created)
            created
        }

        saveAccounts(current)
        setSelectedAccountId(saved.id)
        return saved
    }

    fun deleteAccount(accountId: String) {
        val remaining = loadAccounts().filterNot { it.id == accountId }
        saveAccounts(remaining)
        clearSnapshot(accountId)
        if (getSelectedAccountId() == accountId) {
            setSelectedAccountId(remaining.firstOrNull()?.id)
        }
    }

    fun getSelectedAccountId(): String? {
        val id = prefs.getString(KEY_SELECTED_ID, null)?.trim()
        return id?.takeIf { it.isNotEmpty() }
    }

    fun setSelectedAccountId(id: String?) {
        prefs.edit().apply {
            if (id.isNullOrBlank()) remove(KEY_SELECTED_ID) else putString(KEY_SELECTED_ID, id)
        }.apply()
    }

    fun resolveSelectedAccount(accounts: List<VpsAccountConfig> = loadAccounts()): VpsAccountConfig? {
        if (accounts.isEmpty()) return null
        val selectedId = getSelectedAccountId()
        return accounts.firstOrNull { it.id == selectedId } ?: accounts.first()
    }

    fun loadSnapshot(accountId: String): VpsStatusSnapshot? {
        val raw = prefs.getString(snapshotKey(accountId), null).orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            VpsStatusSnapshot.fromJson(JSONObject(raw))
        }.getOrNull()
    }

    fun saveSnapshot(snapshot: VpsStatusSnapshot) {
        prefs.edit()
            .putString(snapshotKey(snapshot.accountId), snapshot.toJson().toString())
            .apply()
    }

    fun clearSnapshot(accountId: String) {
        prefs.edit().remove(snapshotKey(accountId)).apply()
    }

    private fun snapshotKey(accountId: String): String = "snapshot_$accountId"

    companion object {
        const val PREF_NAME = "vps_monitor"
        private const val KEY_ACCOUNTS = "accounts_json"
        private const val KEY_SELECTED_ID = "selected_account_id"

        fun maskSecret(value: String): String {
            val trimmed = value.trim()
            if (trimmed.length <= 4) return "••••"
            return "••••" + trimmed.takeLast(4)
        }
    }
}
