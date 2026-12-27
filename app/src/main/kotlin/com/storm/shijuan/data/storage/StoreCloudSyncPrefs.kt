package com.storm.shijuan.data.storage

import android.content.SharedPreferences
import com.storm.shijuan.data.core.DevLog
import com.storm.shijuan.data.sync.CloudSyncConfig
import com.storm.shijuan.data.sync.CloudSyncManager
import com.storm.shijuan.data.sync.CloudSyncProvider
import com.storm.shijuan.data.sync.CloudSyncStrategy
import org.json.JSONObject


internal class StoreCloudSyncPrefs(
    private val sp: SharedPreferences,
) {
    fun cloudSyncConfig(): CloudSyncConfig {
        val raw = sp.getString("cloud_sync_cfg_v1", null) ?: return CloudSyncConfig()
        return runCatching {
            val o = JSONObject(raw)
            val rawD1Endpoint = o.optString("d1Endpoint").trim()
            val normD1Endpoint = rawD1Endpoint.trimEnd('/').lowercase(java.util.Locale.US)
            val resolvedD1Endpoint = if (
                rawD1Endpoint.isBlank() ||
                normD1Endpoint == "https://shijuan-sync.us.ci" ||
                normD1Endpoint == "http://shijuan-sync.us.ci"
            ) {
                CloudSyncManager.DEFAULT_D1_ENDPOINT
            } else {
                rawD1Endpoint
            }
            CloudSyncConfig(
                provider = CloudSyncProvider.fromId(o.optString("provider")),
                autoSync = o.optBoolean("autoSync", true),
                wifiOnly = o.optBoolean("wifiOnly", false),
                syncOnOpenBook = o.optBoolean("syncOnOpenBook", true),
                promptBeforeJump = o.optBoolean("promptBeforeJump", true),
                syncOnExitReader = o.optBoolean("syncOnExitReader", true),
                syncOnLaunch = o.optBoolean("syncOnLaunch", true),
                syncShelfBooks = o.optBoolean("syncShelfBooks", true),
                syncHighlights = o.optBoolean("syncHighlights", true),
                strategy = CloudSyncStrategy.fromId(o.optString("strategy")),
                d1Endpoint = resolvedD1Endpoint,
                syncCode = SecureStore.decrypt(o.optString("syncCode")),
                webdavUrl = o.optString("webdavUrl"),
                webdavUser = o.optString("webdavUser"),
                webdavPassword = SecureStore.decrypt(o.optString("webdavPassword")),
                webdavDir = o.optString("webdavDir").ifBlank { "Shijuan" },
                webdavKeepSnapshots = o.optInt("webdavKeepSnapshots", 5).coerceIn(0, 20),
                lastSyncAt = o.optLong("lastSyncAt", 0L),
                lastSyncOk = o.optBoolean("lastSyncOk", false),
                lastSyncSummary = o.optString("lastSyncSummary"),
                lastPayloadHash = o.optString("lastPayloadHash"),
                lastRemoteEtag = o.optString("lastRemoteEtag"),
                lastRemoteDevice = o.optString("lastRemoteDevice"),
            )
        }.getOrDefault(CloudSyncConfig())
    }

    fun saveCloudSyncConfig(cfg: CloudSyncConfig): Boolean {
        val encSyncCode = if (cfg.syncCode.isBlank()) {
            ""
        } else {
            SecureStore.encryptResult(cfg.syncCode.trim()).getOrElse { err ->
                DevLog.e("SecureStore", "同步码加密失败，拒绝明文保存", err)
                return false
            }
        }
        val encWebdavPass = if (cfg.webdavPassword.isEmpty()) {
            ""
        } else {
            SecureStore.encryptResult(cfg.webdavPassword).getOrElse { err ->
                DevLog.e("SecureStore", "WebDAV 密码加密失败，拒绝明文保存", err)
                return false
            }
        }
        val o = JSONObject().apply {
            put("provider", cfg.provider.id)
            put("autoSync", cfg.autoSync)
            put("wifiOnly", cfg.wifiOnly)
            put("syncOnOpenBook", cfg.syncOnOpenBook)
            put("promptBeforeJump", cfg.promptBeforeJump)
            put("syncOnExitReader", cfg.syncOnExitReader)
            put("syncOnLaunch", cfg.syncOnLaunch)
            put("syncShelfBooks", cfg.syncShelfBooks)
            put("syncHighlights", cfg.syncHighlights)
            put("strategy", cfg.strategy.id)
            put("d1Endpoint", cfg.d1Endpoint.trim().ifBlank { CloudSyncManager.DEFAULT_D1_ENDPOINT })
            put("syncCode", encSyncCode)
            put("webdavUrl", cfg.webdavUrl.trim())
            put("webdavUser", cfg.webdavUser.trim())
            put("webdavPassword", encWebdavPass)
            put("webdavDir", cfg.webdavDir.trim().ifBlank { "Shijuan" })
            put("webdavKeepSnapshots", cfg.webdavKeepSnapshots.coerceIn(0, 20))
            put("lastSyncAt", cfg.lastSyncAt)
            put("lastSyncOk", cfg.lastSyncOk)
            put("lastSyncSummary", cfg.lastSyncSummary)
            put("lastPayloadHash", cfg.lastPayloadHash)
            put("lastRemoteEtag", cfg.lastRemoteEtag)
            put("lastRemoteDevice", cfg.lastRemoteDevice)
        }
        sp.edit().putString("cloud_sync_cfg_v1", o.toString()).apply()
        return true
    }
}
