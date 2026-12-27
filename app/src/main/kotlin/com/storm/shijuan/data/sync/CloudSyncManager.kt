package com.storm.shijuan.data.sync

import android.content.Context
import android.os.Build
import com.storm.shijuan.data.core.DevLog
import com.storm.shijuan.data.model.Book
import com.storm.shijuan.data.network.Offline
import com.storm.shijuan.data.storage.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.*
import javax.net.ssl.SSLException


/**
 * 拾卷云同步统一调度器：
 * - 支持官方 Cloudflare D1 同步码与 WebDAV 网盘双通道
 * - 端到端加密 + 内容指纹防重复写入 + 乐观锁冲突自动拉取合并重传
 * - 参考静读天下专业版自动同步时机：启动拉取、退阅读/切后台防抖上传
 */
object CloudSyncManager {
    const val DEFAULT_D1_ENDPOINT = "https://shijuan-sync.pages.dev"

    private const val AUTO_PUSH_COOLDOWN_MS = 90_000L
    private const val READER_EXIT_COOLDOWN_MS = 25_000L
    private const val AUTO_LAUNCH_COOLDOWN_MS = 30_000L

    private val USER_ERROR_PREFIXES = listOf(
        "请先",
        "请填写",
        "同步码",
        "同步包",
        "同步过于频繁",
        "解密失败",
        "云端",
        "连接失败",
        "WebDAV",
        "上传",
        "服务端",
        "服务器",
    )

    internal fun formatConnectionError(t: Throwable): String {
        val msg = t.message?.trim().orEmpty()
        if (t is IllegalArgumentException || t is IllegalStateException) {
            if (msg.startsWith("服务端返回 HTTP ")) {
                val code = msg.removePrefix("服务端返回 HTTP ").trim()
                if (code.isNotEmpty()) return "连接失败（HTTP $code）"
            }
            if (USER_ERROR_PREFIXES.any { msg.startsWith(it) }) {
                return msg
            }
        }
        return when (t) {
            is UnknownHostException -> "连接失败（ERR_DNS）"
            is SocketTimeoutException -> "连接失败（ERR_TIMEOUT）"
            is ConnectException -> "连接失败（ERR_CONNECT）"
            is SSLException -> "连接失败（ERR_SSL）"
            is IOException -> {
                if (msg.contains("连接失败") || msg.contains("HTTP ") || msg.contains("同步码") || msg.contains("WebDAV")) {
                    msg
                } else {
                    "连接失败（ERR_NETWORK）"
                }
            }
            else -> "连接失败（ERR_UNKNOWN）"
        }
    }

    private val syncMutex = Mutex()
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastAutoPushMs = 0L
    @Volatile
    private var lastAutoLaunchMs = 0L

    private fun currentDeviceName(): String {
        val brand = runCatching { Build.BRAND.orEmpty() }.getOrDefault("")
        val model = runCatching { Build.MODEL.orEmpty() }.getOrDefault("")
        val combined = listOf(brand, model)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }
            .joinToString(" ")
        return combined.ifBlank { "Android" }.take(32)
    }

    private fun canAutoSyncNetwork(ctx: Context, cfg: CloudSyncConfig): Boolean {
        if (!Offline.isOnline(ctx)) return false
        if (cfg.wifiOnly && !Offline.isWifi(ctx)) return false
        return true
    }

    /** 立即执行一次完整同步（支持指定覆盖策略，默认按用户配置的策略执行） */
    suspend fun syncNow(
        ctx: Context,
        store: Store,
        overrideStrategy: CloudSyncStrategy? = null,
        skipIfUnchanged: Boolean = false,
    ): CloudSyncOutcome = syncMutex.withLock {
        val cfg = store.cloudSyncConfig()
        if (cfg.provider == CloudSyncProvider.NONE) {
            return@withLock CloudSyncOutcome(false, "未启用云同步")
        }
        if (!cfg.isConfigured) {
            val hint = if (cfg.provider == CloudSyncProvider.OFFICIAL_D1) "请先生成或填写同步码" else "请先填写 WebDAV 地址"
            return@withLock CloudSyncOutcome(false, hint)
        }
        if (!Offline.isOnline(ctx)) {
            return@withLock CloudSyncOutcome(false, "当前无网络连接")
        }

        val strategy = overrideStrategy ?: cfg.strategy
        val localData = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
        val localFingerprint = ShijuanBackup.contentFingerprint(localData)

        return@withLock try {
            val outcome = when (strategy) {
                CloudSyncStrategy.LOCAL_FIRST -> executePushOnly(store, cfg, localData, localFingerprint, skipIfUnchanged)
                CloudSyncStrategy.REMOTE_FIRST -> executePullOverwrite(store, cfg)
                CloudSyncStrategy.SMART_MERGE -> executeSmartMerge(store, cfg, localData, localFingerprint, skipIfUnchanged)
            }
            outcome
        } catch (e: Exception) {
            val msg = formatConnectionError(e)
            DevLog.e("CloudSync", "同步异常: $msg", e)
            store.saveCloudSyncConfig(
                cfg.copy(
                    lastSyncAt = System.currentTimeMillis(),
                    lastSyncOk = false,
                    lastSyncSummary = msg,
                )
            )
            CloudSyncOutcome(false, msg)
        }
    }

    private fun executePushOnly(
        store: Store,
        cfg: CloudSyncConfig,
        localData: ShijuanBackup.BackupData,
        localFingerprint: String,
        skipIfUnchanged: Boolean,
    ): CloudSyncOutcome {
        if (skipIfUnchanged && localFingerprint == cfg.lastPayloadHash) {
            return CloudSyncOutcome(true, "本地无变更，无需上传", skipped = true)
        }
        val now = System.currentTimeMillis()
        val deviceId = store.syncDeviceId()
        val pushData = if (deviceId.isNotBlank()) {
            val updatedWatermarks = TombstoneLogic.mergeDeviceWatermarks(
                local = localData.deviceWatermarks,
                remote = emptyMap(),
                currentDeviceId = deviceId,
                nowMs = now,
            )
            localData.copy(deviceWatermarks = updatedWatermarks)
        } else {
            localData
        }
        val bytes = ShijuanBackup.encode(pushData)
        val push = pushRaw(cfg, bytes, ifMatch = "")
        if (!push.ok) error(push.error.ifBlank { "上传云端失败" })
        if (deviceId.isNotBlank()) {
            store.tombstoneStore.replaceAll(
                newEntries = pushData.tombstones,
                newHorizonMs = pushData.tombstoneHorizonMs,
                newWatermarks = pushData.deviceWatermarks,
                nowMs = now,
            )
        }
        val summary = "已上传：${localData.novels.size} 本小说，${localData.comics.size} 部漫画"
        store.saveCloudSyncConfig(
            cfg.copy(
                lastSyncAt = now,
                lastSyncOk = true,
                lastSyncSummary = summary,
                lastPayloadHash = localFingerprint,
                lastRemoteEtag = push.etag.ifBlank { cfg.lastRemoteEtag },
                lastRemoteDevice = currentDeviceName(),
            )
        )
        return CloudSyncOutcome(true, summary, uploaded = true, remoteDevice = currentDeviceName())
    }

    private fun executePullOverwrite(store: Store, cfg: CloudSyncConfig): CloudSyncOutcome {
        val pull = pullRaw(cfg, ifNoneMatch = "")
        if (pull.notFound || pull.payload == null) {
            error("云端暂无同步数据")
        }
        val remoteData = ShijuanBackup.parseFromBytes(pull.payload)
        val res = ShijuanBackup.applyBackup(store, remoteData, overwrite = true)
        val newLocal = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
        val newHash = ShijuanBackup.contentFingerprint(newLocal)
        val summary = "已从云端恢复：${res.totalNovels} 本小说，${res.totalComics} 部漫画"
        store.saveCloudSyncConfig(
            cfg.copy(
                lastSyncAt = System.currentTimeMillis(),
                lastSyncOk = true,
                lastSyncSummary = summary,
                lastPayloadHash = newHash,
                lastRemoteEtag = pull.etag.ifBlank { cfg.lastRemoteEtag },
                lastRemoteDevice = decodeDeviceName(pull.deviceName).ifBlank { cfg.lastRemoteDevice },
            )
        )
        return CloudSyncOutcome(true, summary, changedLocal = true, remoteDevice = decodeDeviceName(pull.deviceName))
    }

    internal data class SmartMergePlan(
        val localTarget: ShijuanBackup.BackupData,
        val cloudTarget: ShijuanBackup.BackupData,
        val localChanged: Boolean,
        val needUpload: Boolean,
        val staleRecovered: Boolean,
    )

    internal fun shouldPushWatermarkAck(
        deviceId: String,
        remoteData: ShijuanBackup.BackupData,
    ): Boolean {
        val cleanId = deviceId.trim()
        if (cleanId.isBlank()) return false
        val remoteWm = remoteData.deviceWatermarks[cleanId] ?: 0L
        if (remoteWm <= 0L) return true
        val latestTombstoneTs = maxOf(
            remoteData.tombstoneHorizonMs,
            remoteData.tombstones.maxOfOrNull { maxOf(it.deletedAt, it.restoredAt) } ?: 0L,
        )
        return remoteWm < latestTombstoneTs
    }

    internal fun buildSmartMergePlan(
        local: ShijuanBackup.BackupData,
        remote: ShijuanBackup.BackupData?,
        syncShelfBooks: Boolean,
        syncHighlights: Boolean,
        localLastSyncAt: Long,
        deviceId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): SmartMergePlan {
        if (remote == null) {
            val cloudWithWm = if (deviceId.isNotBlank()) {
                local.copy(
                    deviceWatermarks = TombstoneLogic.mergeDeviceWatermarks(
                        local = local.deviceWatermarks,
                        remote = emptyMap(),
                        currentDeviceId = deviceId,
                        nowMs = nowMs,
                    )
                )
            } else {
                local
            }
            return SmartMergePlan(
                localTarget = local,
                cloudTarget = cloudWithWm,
                localChanged = false,
                needUpload = true,
                staleRecovered = false,
            )
        }

        val staleRecovered = TombstoneLogic.isStaleDevice(localLastSyncAt, remote.tombstoneHorizonMs)
        val initialLocalHash = ShijuanBackup.contentFingerprint(local)
        val remoteHash = ShijuanBackup.contentFingerprint(remote)
        val effectiveNow = maxOf(
            nowMs,
            local.exportedAt,
            remote.exportedAt,
            remote.tombstoneHorizonMs,
            remote.tombstones.maxOfOrNull { maxOf(it.deletedAt, it.restoredAt) } ?: 0L,
        )

        var localTarget = local
        var cloudTarget = local
        var localChanged = false

        if (remoteHash != initialLocalHash) {
            val mergedForLocalRaw = ShijuanBackup.mergeBackupData(
                local = local,
                remote = remote,
                includeNewShelfBooks = syncShelfBooks,
                nowMs = effectiveNow,
                localLastSyncAt = localLastSyncAt,
                localDeviceId = deviceId,
            )
            // 关闭“同步书签与划线”时，本地不改动笔记/划线，指纹对比也忽略远端笔记差异
            val mergedForLocal = if (syncHighlights) {
                mergedForLocalRaw
            } else {
                mergedForLocalRaw.copy(notes = emptyList(), highlights = emptyMap())
            }
            if (ShijuanBackup.contentFingerprint(mergedForLocal) != initialLocalHash) {
                localChanged = true
            }
            localTarget = mergedForLocal

            // 关闭“同步书签与划线”时，普通智能合并保留云端已有笔记、划线及笔记墓碑，避免抹除其他设备的云端笔记
            val localForCloud = if (syncHighlights) {
                local
            } else {
                local.copy(
                    tombstones = local.tombstones.filterNot { it.entityType == DeletedEntry.TYPE_NOTE },
                )
            }
            // 若关闭“同步书架书籍”，上传云端时仍保留远端已有书籍，避免误删其他设备的书架
            val mergedForCloudRaw = if (syncShelfBooks && syncHighlights) {
                mergedForLocalRaw
            } else {
                ShijuanBackup.mergeBackupData(
                    local = localForCloud,
                    remote = remote,
                    includeNewShelfBooks = true,
                    nowMs = effectiveNow,
                    localLastSyncAt = localLastSyncAt,
                    localDeviceId = deviceId,
                )
            }
            cloudTarget = if (syncHighlights) {
                mergedForCloudRaw
            } else {
                mergedForCloudRaw.copy(
                    notes = remote.notes,
                    highlights = remote.highlights,
                )
            }
        }

        val needWatermarkAck = shouldPushWatermarkAck(deviceId, remote)
        val mergedWatermarks = TombstoneLogic.mergeDeviceWatermarks(
            local = cloudTarget.deviceWatermarks,
            remote = remote.deviceWatermarks,
            currentDeviceId = deviceId,
            nowMs = effectiveNow,
        )
        val cloudFinalHash = ShijuanBackup.contentFingerprint(cloudTarget)
        val needUpload = cloudFinalHash != remoteHash || needWatermarkAck
        if (needUpload && deviceId.isNotBlank()) {
            cloudTarget = cloudTarget.copy(deviceWatermarks = mergedWatermarks)
        }

        return SmartMergePlan(
            localTarget = localTarget,
            cloudTarget = cloudTarget,
            localChanged = localChanged,
            needUpload = needUpload,
            staleRecovered = staleRecovered,
        )
    }

    private fun executeSmartMerge(
        store: Store,
        cfg: CloudSyncConfig,
        initialLocal: ShijuanBackup.BackupData,
        initialLocalHash: String,
        skipIfUnchanged: Boolean,
    ): CloudSyncOutcome {
        val localChanged = initialLocalHash != cfg.lastPayloadHash
        // 若本地没变化且有上次的 ETag，带 If-None-Match 探查远端，双方均无变化则 304 秒返
        val pull = pullRaw(cfg, ifNoneMatch = if (!localChanged) cfg.lastRemoteEtag else "")
        if (pull.notModified) {
            if (skipIfUnchanged) {
                return CloudSyncOutcome(true, "已是最新，无需同步", skipped = true)
            }
            val summary = "已是最新：${initialLocal.novels.size} 本小说，${initialLocal.comics.size} 部漫画"
            store.saveCloudSyncConfig(
                cfg.copy(
                    lastSyncAt = System.currentTimeMillis(),
                    lastSyncOk = true,
                    lastSyncSummary = summary,
                )
            )
            return CloudSyncOutcome(true, summary, skipped = true)
        }

        val deviceId = store.syncDeviceId()
        val remoteDevice = decodeDeviceName(pull.deviceName)
        var remoteEtag = pull.etag
        val remoteData = if (!pull.notFound && pull.payload != null) {
            ShijuanBackup.parseFromBytes(pull.payload)
        } else {
            null
        }

        val initialPlan = buildSmartMergePlan(
            local = initialLocal,
            remote = remoteData,
            syncShelfBooks = cfg.syncShelfBooks,
            syncHighlights = cfg.syncHighlights,
            localLastSyncAt = cfg.lastSyncAt,
            deviceId = deviceId,
        )
        var localWorking = initialPlan.localTarget
        var cloudWorking = initialPlan.cloudTarget
        var changedLocal = false
        var staleRecovered = initialPlan.staleRecovered

        if (initialPlan.localChanged) {
            ShijuanBackup.applyBackup(
                store = store,
                data = localWorking,
                overwrite = true,
                includeHighlights = cfg.syncHighlights,
            )
            changedLocal = true
        }

        var uploaded = false
        if (initialPlan.needUpload) {
            val bytes = ShijuanBackup.encode(cloudWorking)
            var push = pushRaw(cfg, bytes, ifMatch = remoteEtag)
            var didPush = true
            // 遇到并发 409 冲突：再拉一次最新远端合并重传一次
            if (push.conflict) {
                val retryPull = pullRaw(cfg, ifNoneMatch = "")
                if (!retryPull.notFound && retryPull.payload != null) {
                    val latestRemote = ShijuanBackup.parseFromBytes(retryPull.payload)
                    val retryPlan = buildSmartMergePlan(
                        local = localWorking,
                        remote = latestRemote,
                        syncShelfBooks = cfg.syncShelfBooks,
                        syncHighlights = cfg.syncHighlights,
                        localLastSyncAt = cfg.lastSyncAt,
                        deviceId = deviceId,
                    )
                    if (retryPlan.staleRecovered) staleRecovered = true
                    localWorking = retryPlan.localTarget
                    if (retryPlan.localChanged) {
                        ShijuanBackup.applyBackup(
                            store = store,
                            data = localWorking,
                            overwrite = true,
                            includeHighlights = cfg.syncHighlights,
                        )
                        changedLocal = true
                    }
                    cloudWorking = retryPlan.cloudTarget
                    remoteEtag = retryPull.etag
                    if (retryPlan.needUpload) {
                        push = pushRaw(cfg, ShijuanBackup.encode(cloudWorking), ifMatch = remoteEtag)
                    } else {
                        didPush = false
                        push = RemotePushResult(ok = true, etag = remoteEtag)
                    }
                } else {
                    push = pushRaw(cfg, ShijuanBackup.encode(cloudWorking), ifMatch = remoteEtag)
                }
            }
            if (!push.ok) error(push.error.ifBlank { "上传合并结果失败" })
            remoteEtag = push.etag.ifBlank { remoteEtag }
            uploaded = didPush
            if (!changedLocal && uploaded && deviceId.isNotBlank()) {
                store.tombstoneStore.replaceAll(
                    newEntries = localWorking.tombstones,
                    newHorizonMs = maxOf(localWorking.tombstoneHorizonMs, cloudWorking.tombstoneHorizonMs),
                    newWatermarks = cloudWorking.deviceWatermarks,
                )
            }
        }

        val actionLabel = when {
            changedLocal && uploaded -> "双向合并完成"
            changedLocal -> "已从云端合并"
            uploaded -> "已上传最新进度"
            else -> "已是最新"
        }
        val staleNote = if (staleRecovered) "（长期离线已按云端水位防复活）" else ""
        val summary = "$actionLabel：${localWorking.novels.size} 本小说，${localWorking.comics.size} 部漫画$staleNote"
        val persistedLocal = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
        store.saveCloudSyncConfig(
            cfg.copy(
                lastSyncAt = System.currentTimeMillis(),
                lastSyncOk = true,
                lastSyncSummary = summary,
                lastPayloadHash = ShijuanBackup.contentFingerprint(persistedLocal),
                lastRemoteEtag = remoteEtag,
                lastRemoteDevice = if (uploaded) currentDeviceName() else remoteDevice.ifBlank { cfg.lastRemoteDevice },
            )
        )
        return CloudSyncOutcome(
            ok = true,
            summary = summary,
            changedLocal = changedLocal,
            uploaded = uploaded,
            remoteDevice = if (uploaded) currentDeviceName() else remoteDevice,
        )
    }

    private fun pullRaw(cfg: CloudSyncConfig, ifNoneMatch: String): RemotePullResult = when (cfg.provider) {
        CloudSyncProvider.OFFICIAL_D1 -> D1SyncClient.pull(cfg.d1Endpoint, cfg.syncCode, ifNoneMatch)
        CloudSyncProvider.WEBDAV -> WebDavSyncClient.pull(cfg.webdavUrl, cfg.webdavUser, cfg.webdavPassword, cfg.webdavDir, ifNoneMatch)
        CloudSyncProvider.NONE -> RemotePullResult(notFound = true)
    }

    private fun pushRaw(cfg: CloudSyncConfig, payload: ByteArray, ifMatch: String): RemotePushResult = when (cfg.provider) {
        CloudSyncProvider.OFFICIAL_D1 -> D1SyncClient.push(cfg.d1Endpoint, cfg.syncCode, payload, currentDeviceName(), ifMatch)
        CloudSyncProvider.WEBDAV -> WebDavSyncClient.push(
            cfg.webdavUrl, cfg.webdavUser, cfg.webdavPassword, cfg.webdavDir, payload, cfg.webdavKeepSnapshots,
        )
        CloudSyncProvider.NONE -> RemotePushResult(false, error = "未启用云同步")
    }

    private fun decodeDeviceName(raw: String): String =
        runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).trim()

    /** 测试当前配置连通性 */
    fun testConnection(cfg: CloudSyncConfig): Result<String> = when (cfg.provider) {
        CloudSyncProvider.NONE -> Result.failure(IllegalStateException("请先选择一种云同步方式"))
        CloudSyncProvider.OFFICIAL_D1 -> D1SyncClient.testConnection(cfg.d1Endpoint, cfg.syncCode)
        CloudSyncProvider.WEBDAV -> WebDavSyncClient.testConnection(cfg.webdavUrl, cfg.webdavUser, cfg.webdavPassword, cfg.webdavDir)
    }

    /** 列出 WebDAV 历史快照 */
    fun listWebDavSnapshots(cfg: CloudSyncConfig): Result<List<WebDavSnapshot>> {
        if (cfg.provider != CloudSyncProvider.WEBDAV || !cfg.isConfigured) {
            return Result.failure(IllegalStateException("请先配置 WebDAV 服务器"))
        }
        return WebDavSyncClient.listSnapshots(cfg.webdavUrl, cfg.webdavUser, cfg.webdavPassword, cfg.webdavDir)
    }

    /** 从指定 WebDAV 历史快照恢复 */
    fun restoreWebDavSnapshot(store: Store, cfg: CloudSyncConfig, snapshot: WebDavSnapshot, overwrite: Boolean): Result<String> = runCatching {
        val bytes = WebDavSyncClient.pullSnapshot(cfg.webdavUser, cfg.webdavPassword, snapshot.url).getOrThrow()
        val data = ShijuanBackup.parseFromBytes(bytes)
        val res = if (overwrite) {
            ShijuanBackup.applyBackup(store, data, overwrite = true)
        } else {
            val local = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
            val merged = ShijuanBackup.mergeBackupData(
                local = local,
                remote = data,
                includeNewShelfBooks = cfg.syncShelfBooks,
                localLastSyncAt = cfg.lastSyncAt,
                localDeviceId = store.syncDeviceId(),
            )
            ShijuanBackup.applyBackup(store, merged, overwrite = true, includeHighlights = cfg.syncHighlights)
        }
        val modeText = if (overwrite) "覆盖恢复" else "合并恢复"
        "已从快照$modeText：${res.totalNovels} 本小说，${res.totalComics} 部漫画"
    }

    /**
     * 比较本地与云端指定书籍的阅读进度，仅当云端存在更新或更靠后的位置时返回跳转提示。
     */
    internal fun findNewerRemoteProgress(
        localData: ShijuanBackup.BackupData,
        remoteData: ShijuanBackup.BackupData,
        bookUrl: String,
        sourceId: String,
        currentChapterIndex: Int,
        currentPageIndex: Int,
        remoteDevice: String = "",
        remoteEtag: String = "",
    ): RemoteBookProgressHint? {
        val remoteShelf = remoteData.novels.firstOrNull { it.book.url == bookUrl && it.book.sourceId == sourceId }
            ?: remoteData.novels.firstOrNull { it.book.url == bookUrl }
        val remoteRec = remoteData.readingRecords.firstOrNull { it.book.url == bookUrl && it.book.sourceId == sourceId }
            ?: remoteData.readingRecords.firstOrNull { it.book.url == bookUrl }
        val remoteProg = remoteData.progresses[bookUrl]
        if (remoteShelf == null && remoteRec == null && remoteProg == null) return null

        var remoteCh = 0
        var remoteChName = ""
        var remotePage = 0
        var remoteLastReadAt = 0L

        if (remoteShelf != null && remoteRec != null) {
            val pickRec = when {
                remoteRec.lastReadAt != remoteShelf.lastReadAt -> remoteRec.lastReadAt > remoteShelf.lastReadAt
                remoteRec.chapterIndex != remoteShelf.chapterIndex -> remoteRec.chapterIndex > remoteShelf.chapterIndex
                else -> remoteRec.pageIndex > remoteShelf.pageIndex
            }
            if (pickRec) {
                remoteCh = remoteRec.chapterIndex
                remoteChName = remoteRec.chapterName
                remotePage = remoteRec.pageIndex
                remoteLastReadAt = remoteRec.lastReadAt
            } else {
                remoteCh = remoteShelf.chapterIndex
                remoteChName = remoteShelf.chapterName
                remotePage = remoteShelf.pageIndex
                remoteLastReadAt = remoteShelf.lastReadAt
            }
        } else if (remoteShelf != null) {
            remoteCh = remoteShelf.chapterIndex
            remoteChName = remoteShelf.chapterName
            remotePage = remoteShelf.pageIndex
            remoteLastReadAt = remoteShelf.lastReadAt
        } else if (remoteRec != null) {
            remoteCh = remoteRec.chapterIndex
            remoteChName = remoteRec.chapterName
            remotePage = remoteRec.pageIndex
            remoteLastReadAt = remoteRec.lastReadAt
        }

        if (remoteProg != null) {
            if (remoteShelf == null && remoteRec == null) {
                remoteCh = remoteProg.chapterIndex
                remotePage = remoteProg.page
                remoteLastReadAt = remoteData.exportedAt
            } else if (remoteProg.chapterIndex == remoteCh && remotePage == 0 && remoteProg.page > 0) {
                remotePage = remoteProg.page
            }
        }

        if (remoteCh == currentChapterIndex && remotePage == currentPageIndex) return null

        val localShelf = localData.novels.firstOrNull { it.book.url == bookUrl && it.book.sourceId == sourceId }
            ?: localData.novels.firstOrNull { it.book.url == bookUrl }
        val localRec = localData.readingRecords.firstOrNull { it.book.url == bookUrl && it.book.sourceId == sourceId }
            ?: localData.readingRecords.firstOrNull { it.book.url == bookUrl }
        val localLastReadAt = maxOf(localShelf?.lastReadAt ?: 0L, localRec?.lastReadAt ?: 0L)

        val remoteFurther = remoteCh > currentChapterIndex ||
            (remoteCh == currentChapterIndex && remotePage > currentPageIndex)
        val isNewer = when {
            remoteLastReadAt > 0L && localLastReadAt > 0L ->
                remoteLastReadAt > localLastReadAt + 1_000L ||
                    (kotlin.math.abs(remoteLastReadAt - localLastReadAt) <= 1_000L && remoteFurther)
            remoteLastReadAt > 0L && localLastReadAt == 0L -> remoteCh > 0 || remotePage > 0
            else -> remoteFurther
        }
        if (!isNewer) return null

        return RemoteBookProgressHint(
            chapterIndex = remoteCh.coerceAtLeast(0),
            chapterName = remoteChName,
            pageIndex = remotePage.coerceAtLeast(0),
            remoteLastReadAt = remoteLastReadAt,
            remoteDevice = remoteDevice,
            remoteEtag = remoteEtag,
            remoteData = remoteData,
        )
    }

    /** 打开书籍时检查云端是否有更新阅读进度（参考静读天下专业版开书同步逻辑） */
    suspend fun checkBookRemoteProgress(
        ctx: Context,
        store: Store,
        book: Book,
        currentChapterIndex: Int,
        currentPageIndex: Int,
    ): RemoteBookProgressHint? = syncMutex.withLock {
        val cfg = store.cloudSyncConfig()
        if (!cfg.autoSync || !cfg.syncOnOpenBook || !cfg.isConfigured) return@withLock null
        if (!canAutoSyncNetwork(ctx, cfg)) return@withLock null
        return@withLock try {
            val pull = pullRaw(cfg, ifNoneMatch = cfg.lastRemoteEtag)
            if (pull.notModified || pull.notFound || pull.payload == null) return@withLock null
            val remoteData = ShijuanBackup.parseFromBytes(pull.payload)
            val localData = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
            findNewerRemoteProgress(
                localData = localData,
                remoteData = remoteData,
                bookUrl = book.url,
                sourceId = book.sourceId,
                currentChapterIndex = currentChapterIndex,
                currentPageIndex = currentPageIndex,
                remoteDevice = decodeDeviceName(pull.deviceName),
                remoteEtag = pull.etag,
            )
        } catch (e: Exception) {
            DevLog.d("CloudSync", "开书检查云端进度失败: ${e.message}")
            null
        }
    }

    /** 将开书检查获取的云端最新进度与划线合并写入本地 */
    suspend fun applyRemoteBookProgress(store: Store, hint: RemoteBookProgressHint) = syncMutex.withLock {
        val cfg = store.cloudSyncConfig()
        val local = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
        val merged = ShijuanBackup.mergeBackupData(
            local = local,
            remote = hint.remoteData,
            includeNewShelfBooks = cfg.syncShelfBooks,
            localLastSyncAt = cfg.lastSyncAt,
            localDeviceId = store.syncDeviceId(),
        )
        ShijuanBackup.applyBackup(store, merged, overwrite = true, includeHighlights = cfg.syncHighlights)
        val updatedLocal = ShijuanBackup.snapshotFromStore(store, includeHighlights = cfg.syncHighlights)
        val summary = "已同步阅读进度：${updatedLocal.novels.size} 本小说，${updatedLocal.comics.size} 部漫画"
        store.saveCloudSyncConfig(
            cfg.copy(
                lastSyncAt = System.currentTimeMillis(),
                lastSyncOk = true,
                lastSyncSummary = summary,
                lastPayloadHash = ShijuanBackup.contentFingerprint(updatedLocal),
                lastRemoteEtag = hint.remoteEtag.ifBlank { cfg.lastRemoteEtag },
                lastRemoteDevice = hint.remoteDevice.ifBlank { cfg.lastRemoteDevice },
            )
        )
    }

    /** 启动应用时自动检查云端更新（参考静读天下专业版启动同步逻辑） */
    fun autoSyncOnLaunch(ctx: Context, store: Store, onMerged: ((String) -> Unit)? = null) {
        val cfg = store.cloudSyncConfig()
        if (!cfg.autoSync || !cfg.syncOnLaunch || !cfg.isConfigured) return
        if (!canAutoSyncNetwork(ctx, cfg)) return
        val now = System.currentTimeMillis()
        if (now - lastAutoLaunchMs < AUTO_LAUNCH_COOLDOWN_MS) return
        lastAutoLaunchMs = now
        val appCtx = ctx.applicationContext
        bgScope.launch {
            val outcome = syncNow(appCtx, store, skipIfUnchanged = true)
            if (outcome.ok && outcome.changedLocal) {
                onMerged?.invoke(outcome.summary)
            }
        }
    }

    /** 退出阅读器或应用切后台时防抖自动上传（参考静读天下专业版退书/切后台上传逻辑） */
    fun autoSyncOnPause(ctx: Context, store: Store, forceAfterReader: Boolean = false) {
        val cfg = store.cloudSyncConfig()
        if (!cfg.autoSync || !cfg.syncOnExitReader || !cfg.isConfigured) return
        if (!canAutoSyncNetwork(ctx, cfg)) return
        val now = System.currentTimeMillis()
        val cooldown = if (forceAfterReader) READER_EXIT_COOLDOWN_MS else AUTO_PUSH_COOLDOWN_MS
        if (now - lastAutoPushMs < cooldown) return
        lastAutoPushMs = now
        val appCtx = ctx.applicationContext
        bgScope.launch {
            syncNow(appCtx, store, skipIfUnchanged = true)
        }
    }
}
