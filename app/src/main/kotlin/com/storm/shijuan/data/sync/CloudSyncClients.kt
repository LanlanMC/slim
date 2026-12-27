package com.storm.shijuan.data.sync

import com.storm.shijuan.data.network.Net
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit


/**
 * Cloudflare Workers + D1 官方云同步客户端。
 * 自动复用 Net.applyProxy（含 .us.ci / .workers.dev / .pages.dev Cloudflare 优选 IP）。
 */
internal object D1SyncClient {
    private val OCTET_STREAM = "application/octet-stream".toMediaType()
    const val MAX_PAYLOAD_BYTES = 512 * 1024 // 512 KB 上限，保护 D1 单行容量

    @Volatile
    private var client: OkHttpClient? = null
    @Volatile
    private var clientProxy: Net.ProxyCfg? = null
    @Volatile
    private var clientCfPreferred: Boolean = true

    private fun httpClient(): OkHttpClient {
        val cfg = Net.proxy()
        val cf = Net.isCloudflarePreferredEnabled()
        val cur = client
        if (cur != null && clientProxy == cfg && clientCfPreferred == cf) return cur
        synchronized(this) {
            val cur2 = client
            if (cur2 != null && clientProxy == cfg && clientCfPreferred == cf) return cur2
            val b = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
            runCatching { Net.applyProxy(b, cfg) }
            val built = b.build()
            client = built
            clientProxy = cfg
            clientCfPreferred = cf
            return built
        }
    }

    private fun normalizeEndpoint(endpoint: String): String =
        endpoint.trim().trimEnd('/')

    fun testConnection(endpoint: String, syncCode: String): Result<String> = runCatching {
        val base = normalizeEndpoint(endpoint)
        require(base.startsWith("http://") || base.startsWith("https://")) { "请填写以 http:// 或 https:// 开头的服务地址" }
        val t0 = System.currentTimeMillis()
        val req = Request.Builder()
            .url("$base/health")
            .header("User-Agent", "ShijuanSync/1.0")
            .get()
            .build()
        httpClient().newCall(req).execute().use { resp ->
            val ms = System.currentTimeMillis() - t0
            if (!resp.isSuccessful) {
                error("连接失败（HTTP ${resp.code}）")
            }
            val norm = CloudSyncCrypto.normalizeSyncCode(syncCode)
            if (norm.length >= 12) {
                val syncId = CloudSyncCrypto.deriveSyncId(norm)
                val token = CloudSyncCrypto.deriveAuthToken(norm)
                val headReq = Request.Builder()
                    .url("$base/v1/sync/$syncId")
                    .header("User-Agent", "ShijuanSync/1.0")
                    .header("X-Sync-Token", token)
                    .head()
                    .build()
                httpClient().newCall(headReq).execute().use { hResp ->
                    return@runCatching when (hResp.code) {
                        200 -> "连接正常（${ms}ms），云端已有同步备份"
                        404 -> "连接正常（${ms}ms），云端尚无数据，点击同步即可上传"
                        401, 403 -> error("同步码鉴权失败，请检查同步码")
                        else -> "服务连通（${ms}ms）"
                    }
                }
            }
            "服务连通（${ms}ms）"
        }
    }.recoverCatching { e ->
        throw IllegalStateException(CloudSyncManager.formatConnectionError(e), e)
    }

    fun pull(endpoint: String, syncCode: String, ifNoneMatch: String = ""): RemotePullResult {
        val base = normalizeEndpoint(endpoint)
        val syncId = CloudSyncCrypto.deriveSyncId(syncCode)
        val token = CloudSyncCrypto.deriveAuthToken(syncCode)
        val rb = Request.Builder()
            .url("$base/v1/sync/$syncId")
            .header("User-Agent", "ShijuanSync/1.0")
            .header("X-Sync-Token", token)
            .get()
        if (ifNoneMatch.isNotBlank()) {
            rb.header("If-None-Match", ifNoneMatch)
        }
        httpClient().newCall(rb.build()).execute().use { resp ->
            return when (resp.code) {
                304 -> RemotePullResult(notModified = true, etag = ifNoneMatch)
                404 -> RemotePullResult(notFound = true)
                401, 403 -> throw IOException("同步码校验失败（HTTP ${resp.code}）")
                in 200..299 -> {
                    val encrypted = resp.body?.bytes() ?: ByteArray(0)
                    val plain = CloudSyncCrypto.decrypt(encrypted, syncCode)
                    val etag = resp.header("ETag").orEmpty().trim('"')
                    val dev = resp.header("X-Device-Name").orEmpty()
                    RemotePullResult(payload = plain, etag = etag, deviceName = dev)
                }
                else -> throw IOException("连接失败（HTTP ${resp.code}）")
            }
        }
    }

    fun push(
        endpoint: String,
        syncCode: String,
        plainPayload: ByteArray,
        deviceName: String,
        ifMatch: String = "",
    ): RemotePushResult {
        val encrypted = CloudSyncCrypto.encrypt(plainPayload, syncCode)
        if (encrypted.size > MAX_PAYLOAD_BYTES) {
            return RemotePushResult(false, error = "同步包超过 512 KB 上限（当前 ${encrypted.size / 1024} KB）")
        }
        val base = normalizeEndpoint(endpoint)
        val syncId = CloudSyncCrypto.deriveSyncId(syncCode)
        val token = CloudSyncCrypto.deriveAuthToken(syncCode)
        val safeDev = URLEncoder.encode(deviceName.take(40), "UTF-8")
        val rb = Request.Builder()
            .url("$base/v1/sync/$syncId")
            .header("User-Agent", "ShijuanSync/1.0")
            .header("X-Sync-Token", token)
            .header("X-Device-Name", safeDev)
            .put(encrypted.toRequestBody(OCTET_STREAM))
        if (ifMatch.isNotBlank()) {
            rb.header("If-Match", ifMatch)
        }
        httpClient().newCall(rb.build()).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            return when (resp.code) {
                409 -> RemotePushResult(ok = false, conflict = true, error = "云端已被其他设备更新")
                401, 403 -> RemotePushResult(ok = false, error = "同步码校验失败（HTTP ${resp.code}）")
                413 -> RemotePushResult(ok = false, error = "云端拒绝：同步包过大")
                429 -> RemotePushResult(ok = false, error = "同步过于频繁，请稍后再试")
                in 200..299 -> {
                    val json = runCatching { JSONObject(bodyStr) }.getOrNull()
                    val etag = json?.optString("etag").orEmpty()
                        .ifBlank { resp.header("ETag").orEmpty().trim('"') }
                    RemotePushResult(ok = true, etag = etag)
                }
                else -> {
                    val msg = runCatching { JSONObject(bodyStr).optString("error") }.getOrNull().orEmpty()
                    RemotePushResult(ok = false, error = msg.ifBlank { "连接失败（HTTP ${resp.code}）" })
                }
            }
        }
    }
}

/**
 * 标准 WebDAV 客户端（零第三方依赖，兼容坚果云 / Alist / Nextcloud / 群晖 / 飞牛 NAS 等）。
 */
internal object WebDavSyncClient {
    private val OCTET_STREAM = "application/octet-stream".toMediaType()
    private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
    private const val LATEST_FILE = "shijuan_latest.shijuan"
    private const val SNAPSHOT_DIR = "snapshots"
    private const val PROPFIND_BODY =
        """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/><d:getlastmodified/><d:getetag/><d:resourcetype/></d:prop></d:propfind>"""

    @Volatile
    private var client: OkHttpClient? = null
    @Volatile
    private var clientProxy: Net.ProxyCfg? = null

    private fun httpClient(): OkHttpClient {
        val cfg = Net.proxy()
        val cur = client
        if (cur != null && clientProxy == cfg) return cur
        synchronized(this) {
            val cur2 = client
            if (cur2 != null && clientProxy == cfg) return cur2
            val b = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
            runCatching { Net.applyProxy(b, cfg) }
            val built = b.build()
            client = built
            clientProxy = cfg
            return built
        }
    }

    /** 将用户填写的服务器地址与远程目录规范化拼接（返回带尾斜杠的目录 URL） */
    internal fun resolveSyncDirUrl(serverUrl: String, remoteDir: String): String {
        val base = serverUrl.trim().trimEnd('/')
        val cleanDir = remoteDir.trim().trim('/').split('/').filter { it.isNotBlank() && it != ".." && it != "." }
        if (cleanDir.isEmpty()) return "$base/"
        val encoded = cleanDir.joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
        return "$base/$encoded/"
    }

    private fun authHeader(user: String, pass: String): String? =
        if (user.isNotBlank() || pass.isNotBlank()) Credentials.basic(user, pass, StandardCharsets.UTF_8) else null

    private fun Request.Builder.withAuth(user: String, pass: String): Request.Builder {
        header("User-Agent", "ShijuanWebDAV/1.0")
        authHeader(user, pass)?.let { header("Authorization", it) }
        return this
    }

    private fun mkcol(dirUrl: String, user: String, pass: String): Int {
        val req = Request.Builder()
            .url(dirUrl)
            .withAuth(user, pass)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        return httpClient().newCall(req).execute().use { it.code }
    }

    private fun ensureDirPath(serverUrl: String, remoteDir: String, user: String, pass: String) {
        val base = serverUrl.trim().trimEnd('/')
        val segments = remoteDir.trim().trim('/').split('/').filter { it.isNotBlank() && it != ".." && it != "." }
        var cur = base
        for (seg in segments) {
            val enc = URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
            cur = "$cur/$enc"
            val code = mkcol("$cur/", user, pass)
            // 201 Created / 405 Already exists / 301 / 409 部分网盘目录已存在
            if (code == 401 || code == 403) {
                throw IOException(friendlyWebDavError(code))
            }
        }
    }

    private fun friendlyWebDavError(code: Int): String = when (code) {
        401 -> "WebDAV 认证失败（401），请检查账号与应用密码"
        403 -> "WebDAV 权限不足（403），请确认目录可读写"
        404 -> "WebDAV 路径不存在（404），请检查服务器地址"
        405 -> "服务器不支持该 WebDAV 方法（405）"
        507 -> "WebDAV 网盘空间不足（507）"
        else -> "WebDAV 请求失败（HTTP $code）"
    }

    fun testConnection(serverUrl: String, user: String, pass: String, remoteDir: String): Result<String> = runCatching {
        val base = serverUrl.trim()
        require(base.startsWith("http://") || base.startsWith("https://")) { "请填写完整的 WebDAV 地址（含 https://）" }
        val t0 = System.currentTimeMillis()
        val probeReq = Request.Builder()
            .url(base.trimEnd('/') + "/")
            .withAuth(user, pass)
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
            .build()
        httpClient().newCall(probeReq).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403 || resp.code == 404) {
                error(friendlyWebDavError(resp.code))
            }
            if (resp.code !in 200..299 && resp.code != 207) {
                error(friendlyWebDavError(resp.code))
            }
        }
        ensureDirPath(base, remoteDir, user, pass)
        val ms = System.currentTimeMillis() - t0
        "WebDAV 连接成功（${ms}ms），目录已就绪"
    }.recoverCatching { e ->
        throw IllegalStateException(CloudSyncManager.formatConnectionError(e), e)
    }

    fun pull(
        serverUrl: String,
        user: String,
        pass: String,
        remoteDir: String,
        ifNoneMatch: String = "",
    ): RemotePullResult {
        val fileUrl = resolveSyncDirUrl(serverUrl, remoteDir) + LATEST_FILE
        val rb = Request.Builder()
            .url(fileUrl)
            .withAuth(user, pass)
            .get()
        if (ifNoneMatch.isNotBlank()) {
            rb.header("If-None-Match", ifNoneMatch)
        }
        httpClient().newCall(rb.build()).execute().use { resp ->
            return when (resp.code) {
                304 -> RemotePullResult(notModified = true, etag = ifNoneMatch)
                404 -> RemotePullResult(notFound = true)
                401, 403 -> throw IOException(friendlyWebDavError(resp.code))
                in 200..299 -> {
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val etag = resp.header("ETag").orEmpty().trim('"')
                    RemotePullResult(payload = bytes, etag = etag)
                }
                else -> throw IOException(friendlyWebDavError(resp.code))
            }
        }
    }

    fun push(
        serverUrl: String,
        user: String,
        pass: String,
        remoteDir: String,
        payload: ByteArray,
        keepSnapshots: Int = 5,
    ): RemotePushResult {
        ensureDirPath(serverUrl, remoteDir, user, pass)
        val dirUrl = resolveSyncDirUrl(serverUrl, remoteDir)
        val latestUrl = dirUrl + LATEST_FILE
        val req = Request.Builder()
            .url(latestUrl)
            .withAuth(user, pass)
            .put(payload.toRequestBody(OCTET_STREAM))
            .build()
        val etag: String
        httpClient().newCall(req).execute().use { resp ->
            if (resp.code !in 200..299) {
                return RemotePushResult(false, error = friendlyWebDavError(resp.code))
            }
            etag = resp.header("ETag").orEmpty().trim('"')
        }

        // 可选写入一份时间戳快照并按保留份数滚动清理（失败不影响主同步）
        if (keepSnapshots > 0) {
            runCatching {
                val snapDirUrl = "$dirUrl$SNAPSHOT_DIR/"
                mkcol(snapDirUrl, user, pass)
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val snapUrl = "${snapDirUrl}shijuan_$stamp.shijuan"
                val snapReq = Request.Builder()
                    .url(snapUrl)
                    .withAuth(user, pass)
                    .put(payload.toRequestBody(OCTET_STREAM))
                    .build()
                httpClient().newCall(snapReq).execute().close()
                pruneSnapshots(snapDirUrl, user, pass, keepSnapshots)
            }
        }

        return RemotePushResult(ok = true, etag = etag)
    }

    fun listSnapshots(serverUrl: String, user: String, pass: String, remoteDir: String): Result<List<WebDavSnapshot>> = runCatching {
        val dirUrl = resolveSyncDirUrl(serverUrl, remoteDir)
        val snapDirUrl = "$dirUrl$SNAPSHOT_DIR/"
        val req = Request.Builder()
            .url(snapDirUrl)
            .withAuth(user, pass)
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
            .build()
        httpClient().newCall(req).execute().use { resp ->
            if (resp.code == 404) return@runCatching emptyList()
            if (resp.code !in 200..299 && resp.code != 207) {
                error(friendlyWebDavError(resp.code))
            }
            val xml = resp.body?.string().orEmpty()
            parsePropfindSnapshots(snapDirUrl, xml)
        }
    }

    fun pullSnapshot(user: String, pass: String, snapshotUrl: String): Result<ByteArray> = runCatching {
        val req = Request.Builder()
            .url(snapshotUrl)
            .withAuth(user, pass)
            .get()
            .build()
        httpClient().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error(friendlyWebDavError(resp.code))
            resp.body?.bytes() ?: error("快照文件为空")
        }
    }

    private fun pruneSnapshots(snapDirUrl: String, user: String, pass: String, keep: Int) {
        val req = Request.Builder()
            .url(snapDirUrl)
            .withAuth(user, pass)
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
            .build()
        val xml = httpClient().newCall(req).execute().use { resp ->
            if (resp.code !in 200..299 && resp.code != 207) return
            resp.body?.string().orEmpty()
        }
        val all = parsePropfindSnapshots(snapDirUrl, xml)
        if (all.size <= keep) return
        for (old in all.drop(keep)) {
            runCatching {
                val del = Request.Builder()
                    .url(old.url)
                    .withAuth(user, pass)
                    .delete()
                    .build()
                httpClient().newCall(del).execute().close()
            }
        }
    }

    private val RESPONSE_BLOCK_REGEX = Regex("""<(?:\w+:)?response\b[^>]*>(.*?)</(?:\w+:)?response>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val HREF_REGEX = Regex("""<(?:\w+:)?href\b[^>]*>(.*?)</(?:\w+:)?href>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LENGTH_REGEX = Regex("""<(?:\w+:)?getcontentlength\b[^>]*>(.*?)</(?:\w+:)?getcontentlength>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val MODIFIED_REGEX = Regex("""<(?:\w+:)?getlastmodified\b[^>]*>(.*?)</(?:\w+:)?getlastmodified>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** 解析标准 WebDAV PROPFIND XML 响应中的 .shijuan 快照列表（按名称倒序，最新在前） */
    internal fun parsePropfindSnapshots(baseDirUrl: String, xml: String): List<WebDavSnapshot> {
        val baseUri = runCatching { URI(baseDirUrl) }.getOrNull() ?: return emptyList()
        val out = ArrayList<WebDavSnapshot>()
        for (m in RESPONSE_BLOCK_REGEX.findAll(xml)) {
            val block = m.groupValues[1]
            val rawHref = HREF_REGEX.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (rawHref.isEmpty() || rawHref.endsWith("/")) continue
            val resolved = runCatching { baseUri.resolve(rawHref).toString() }.getOrNull() ?: continue
            val name = resolved.substringAfterLast('/')
            if (!name.endsWith(".shijuan", ignoreCase = true)) continue
            val len = LENGTH_REGEX.find(block)?.groupValues?.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
            val mod = MODIFIED_REGEX.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            out.add(WebDavSnapshot(name = name, url = resolved, sizeBytes = len, lastModified = mod))
        }
        return out.sortedByDescending { it.name }
    }
}

