package com.storm.shijuan.data.sync


/** 云同步通道 */
enum class CloudSyncProvider(val id: String, val label: String) {
    NONE("none", "未启用"),
    OFFICIAL_D1("d1", "官方云同步"),
    WEBDAV("webdav", "WebDAV 网盘");

    companion object {
        fun fromId(id: String?): CloudSyncProvider = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/** 云同步冲突合并策略（参考静读天下专业版） */
enum class CloudSyncStrategy(val id: String, val label: String, val desc: String) {
    SMART_MERGE("merge", "智能双向合并", "按每本书最新阅读时间合并进度与书架"),
    LOCAL_FIRST("push", "以本机为准", "上传本机数据并覆盖云端"),
    REMOTE_FIRST("pull", "以云端为准", "拉取云端数据并覆盖本机");

    companion object {
        fun fromId(id: String?): CloudSyncStrategy = entries.firstOrNull { it.id == id } ?: SMART_MERGE
    }
}

/** 云同步完整配置与最近一次同步状态 */
data class CloudSyncConfig(
    val provider: CloudSyncProvider = CloudSyncProvider.NONE,
    val autoSync: Boolean = true,
    val wifiOnly: Boolean = false,
    val syncOnOpenBook: Boolean = true,
    val promptBeforeJump: Boolean = true,
    val syncOnExitReader: Boolean = true,
    val syncOnLaunch: Boolean = true,
    val syncShelfBooks: Boolean = true,
    val syncHighlights: Boolean = true,
    val strategy: CloudSyncStrategy = CloudSyncStrategy.SMART_MERGE,
    // 官方 Cloudflare Workers + D1 同步码
    val d1Endpoint: String = CloudSyncManager.DEFAULT_D1_ENDPOINT,
    val syncCode: String = "",
    // WebDAV 用户自填配置
    val webdavUrl: String = "",
    val webdavUser: String = "",
    val webdavPassword: String = "",
    val webdavDir: String = "Shijuan",
    val webdavKeepSnapshots: Int = 5,
    // 最近同步状态
    val lastSyncAt: Long = 0L,
    val lastSyncOk: Boolean = false,
    val lastSyncSummary: String = "",
    val lastPayloadHash: String = "",
    val lastRemoteEtag: String = "",
    val lastRemoteDevice: String = "",
) {
    val isConfigured: Boolean
        get() = when (provider) {
            CloudSyncProvider.NONE -> false
            CloudSyncProvider.OFFICIAL_D1 -> CloudSyncCrypto.normalizeSyncCode(syncCode).length >= 12 &&
                d1Endpoint.trim().startsWith("http")
            CloudSyncProvider.WEBDAV -> webdavUrl.trim().startsWith("http")
        }
}

/** 打开书籍时探测到的云端更新阅读进度（供阅读器询问确认或自动跳转） */
data class RemoteBookProgressHint(
    val chapterIndex: Int,
    val chapterName: String,
    val pageIndex: Int,
    val remoteLastReadAt: Long,
    val remoteDevice: String,
    val remoteEtag: String,
    val remoteData: ShijuanBackup.BackupData,
)

/** WebDAV 远端历史快照记录 */
data class WebDavSnapshot(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val lastModified: String,
)

/** 单次云同步执行结果 */
data class CloudSyncOutcome(
    val ok: Boolean,
    val summary: String,
    val changedLocal: Boolean = false,
    val uploaded: Boolean = false,
    val skipped: Boolean = false,
    val remoteDevice: String = "",
)


/** 内部拉取结果 */
internal data class RemotePullResult(
    val notModified: Boolean = false,
    val notFound: Boolean = false,
    val payload: ByteArray? = null,
    val etag: String = "",
    val deviceName: String = "",
)

/** 内部推送结果 */
internal data class RemotePushResult(
    val ok: Boolean,
    val conflict: Boolean = false,
    val etag: String = "",
    val error: String = "",
)

