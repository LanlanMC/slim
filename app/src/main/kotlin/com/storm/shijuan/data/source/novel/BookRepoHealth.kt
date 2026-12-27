package com.storm.shijuan.data.source.novel

import com.storm.shijuan.data.storage.Store
import org.json.JSONObject
import java.util.concurrent.*


internal class BookRepoHealth(private val storeProvider: () -> Store?) {
    val sourceMetrics = java.util.concurrent.ConcurrentHashMap<String, SourceHealthMetrics>()

    internal fun persistMetrics(store: Store?) {
        val store = store ?: return
        runCatching {
            val json = JSONObject()
            sourceMetrics.forEach { (id, m) ->
                json.put(id, JSONObject().apply {
                    put("sourceId", m.sourceId)
                    put("totalRequests", m.totalRequests)
                    put("successCount", m.successCount)
                    put("failureCount", m.failureCount)
                    put("consecutiveFailures", m.consecutiveFailures)
                    put("lastSuccessMs", m.lastSuccessMs)
                    put("lastFailMs", m.lastFailMs)
                    put("lastFailStatus", m.lastFailStatus.name)
                    put("lastFailHttpCode", m.lastFailHttpCode)
                    put("lastFailMsg", m.lastFailMsg)
                    put("searchTotal", m.searchTotal)
                    put("searchSuccess", m.searchSuccess)
                    put("tocTotal", m.tocTotal)
                    put("tocSuccess", m.tocSuccess)
                    put("contentTotal", m.contentTotal)
                    put("contentSuccess", m.contentSuccess)
                })
            }
            store.saveSourceMetrics(json.toString())
        }
    }

    internal fun loadPersistedMetrics(store: Store) {
        val raw = store.loadSourceMetrics() ?: return
        runCatching {
            val json = JSONObject(raw)
            json.keys().forEach { id ->
                val o = json.optJSONObject(id) ?: return@forEach
                val m = SourceHealthMetrics(
                    sourceId = id,
                    totalRequests = o.optInt("totalRequests", 0),
                    successCount = o.optInt("successCount", 0),
                    failureCount = o.optInt("failureCount", 0),
                    consecutiveFailures = o.optInt("consecutiveFailures", 0),
                    lastSuccessMs = o.optLong("lastSuccessMs", 0L),
                    lastFailMs = o.optLong("lastFailMs", 0L),
                    lastFailStatus = runCatching { SourceStatus.valueOf(o.optString("lastFailStatus")) }.getOrDefault(SourceStatus.UNVERIFIED),
                    lastFailHttpCode = o.optInt("lastFailHttpCode", 0),
                    lastFailMsg = o.optString("lastFailMsg", ""),
                    searchTotal = o.optInt("searchTotal", 0),
                    searchSuccess = o.optInt("searchSuccess", 0),
                    tocTotal = o.optInt("tocTotal", 0),
                    tocSuccess = o.optInt("tocSuccess", 0),
                    contentTotal = o.optInt("contentTotal", 0),
                    contentSuccess = o.optInt("contentSuccess", 0),
                )
                sourceMetrics[id] = m
            }
        }
    }

    fun classifyStatus(ok: Boolean, httpCode: Int, error: String, booksCount: Int): SourceStatus {
        if (ok && booksCount > 0) return SourceStatus.NORMAL
        if (httpCode == 403 || httpCode == 429 || error.contains("Cloudflare") || error.contains("403") ||
            error.contains("429") || error.contains("安全质询") || error.contains("拦截") ||
            error.contains("限频") || error.contains("间隔") || error.contains("限制")
        ) {
            return SourceStatus.ACCESS_RESTRICTED
        }
        if (httpCode == 401 || error.contains("登录") || error.contains("VIP") || error.contains("购买")) {
            return SourceStatus.NEEDS_LOGIN
        }
        if (httpCode in 500..599 || httpCode == 404 || error.contains("502") || error.contains("504") ||
            error.contains("连接被拒绝") || error.contains("证书") || error.contains("TLS") ||
            error.contains("DNS") || error.contains("域名解析") || error.contains("无法访问")
        ) {
            return SourceStatus.SITE_ERROR
        }
        if (error.contains("改版") || error.contains("规则") || error.contains("列表") ||
            error.contains("取不到") || error.contains("未解析") || error.contains("没有搜索结果")
        ) {
            return SourceStatus.RULE_INVALID
        }
        if (ok) return SourceStatus.NORMAL
        return SourceStatus.UNVERIFIED
    }

    /** 指数退避阶梯：1m -> 5m -> 30m -> 2h -> 24h 封顶 */
    fun calculateBackoffMs(consecutiveFailures: Int): Long = when (consecutiveFailures) {
        0 -> 0L
        1 -> 20_000L               // 20 秒
        2 -> 300_000L              // 5 分钟
        3 -> 1_800_000L            // 30 分钟
        4 -> 7_200_000L            // 2 小时
        else -> 86_400_000L        // 24 小时封顶
    }

    fun recordSuccess(sourceId: String, res: SourceResult) {
        sourceMetrics.compute(sourceId) { _, old ->
            val prev = old ?: SourceHealthMetrics(sourceId)
            prev.copy(
                totalRequests = prev.totalRequests + 1,
                successCount = prev.successCount + 1,
                searchTotal = prev.searchTotal + 1,
                searchSuccess = prev.searchSuccess + 1,
                lastSuccessMs = System.currentTimeMillis(),
                consecutiveFailures = 0,
                lastResult = res,
            )
        }
        failedUntil.remove(sourceId)
        persistMetrics(storeProvider())
        SourceHealthReporter.record(sourceId, "search", true, res.ms, res.httpCode)
    }

    internal fun shouldCooldownFailure(status: SourceStatus, httpCode: Int, msg: String): Boolean {
        if (status == SourceStatus.NEEDS_LOGIN || status == SourceStatus.RULE_INVALID || status == SourceStatus.NORMAL) {
            return false
        }
        if (httpCode == 401 || httpCode == 403 || httpCode == 404) {
            return false
        }
        if (msg.contains("没搜到这本书") || msg.contains("没有这本书")) {
            return false
        }
        if (httpCode in 500..599) return true
        val lower = msg.lowercase()
        return msg.contains("502") ||
            msg.contains("503") ||
            msg.contains("504") ||
            msg.contains("拒绝连接") ||
            msg.contains("连接被拒绝") ||
            msg.contains("超时") ||
            msg.contains("连接失败") ||
            lower.contains("dns") ||
            lower.contains("sockettimeout") ||
            lower.contains("connectexception")
    }

    fun recordFailure(sourceId: String, status: SourceStatus, httpCode: Int, msg: String) {
        val m = sourceMetrics.compute(sourceId) { _, old ->
            val prev = old ?: SourceHealthMetrics(sourceId)
            val newFailures = prev.consecutiveFailures + 1
            prev.copy(
                totalRequests = prev.totalRequests + 1,
                failureCount = prev.failureCount + 1,
                searchTotal = prev.searchTotal + 1,
                lastFailMs = System.currentTimeMillis(),
                lastFailStatus = status,
                lastFailHttpCode = httpCode,
                lastFailMsg = msg,
                consecutiveFailures = newFailures,
            )
        }
        // 仅对真正的服务端 5xx / 传输层故障触发短期冷却（20s–60s），绝不因空结果/404/需登录拉黑书源
        if (m != null && shouldCooldownFailure(status, httpCode, msg)) {
            val backoff = calculateBackoffMs(m.consecutiveFailures).coerceIn(20_000L, 60_000L)
            markFailed(sourceId, backoff)
        }
        persistMetrics(storeProvider())
        SourceHealthReporter.record(sourceId, "search", false, 0L, httpCode, msg)
    }

    fun recordTocResult(sourceId: String, ok: Boolean, httpCode: Int = 200, error: String = "") {
        sourceMetrics.compute(sourceId) { _, old ->
            val prev = old ?: SourceHealthMetrics(sourceId)
            if (ok) {
                prev.copy(
                    totalRequests = prev.totalRequests + 1,
                    successCount = prev.successCount + 1,
                    tocTotal = prev.tocTotal + 1,
                    tocSuccess = prev.tocSuccess + 1,
                    lastSuccessMs = System.currentTimeMillis(),
                    consecutiveFailures = 0,
                )
            } else {
                val newFailures = prev.consecutiveFailures + 1
                prev.copy(
                    totalRequests = prev.totalRequests + 1,
                    failureCount = prev.failureCount + 1,
                    tocTotal = prev.tocTotal + 1,
                    lastFailMs = System.currentTimeMillis(),
                    lastFailStatus = classifyStatus(false, httpCode, error, 0),
                    lastFailHttpCode = httpCode,
                    lastFailMsg = error,
                    consecutiveFailures = newFailures,
                )
            }
        }
        persistMetrics(storeProvider())
        SourceHealthReporter.record(sourceId, "toc", ok, 0L, httpCode, error)
    }

    fun recordContentResult(sourceId: String, ok: Boolean, httpCode: Int = 200, error: String = "") {
        sourceMetrics.compute(sourceId) { _, old ->
            val prev = old ?: SourceHealthMetrics(sourceId)
            if (ok) {
                prev.copy(
                    totalRequests = prev.totalRequests + 1,
                    successCount = prev.successCount + 1,
                    contentTotal = prev.contentTotal + 1,
                    contentSuccess = prev.contentSuccess + 1,
                    lastSuccessMs = System.currentTimeMillis(),
                    consecutiveFailures = 0,
                )
            } else {
                val newFailures = prev.consecutiveFailures + 1
                prev.copy(
                    totalRequests = prev.totalRequests + 1,
                    failureCount = prev.failureCount + 1,
                    contentTotal = prev.contentTotal + 1,
                    lastFailMs = System.currentTimeMillis(),
                    lastFailStatus = classifyStatus(false, httpCode, error, 0),
                    lastFailHttpCode = httpCode,
                    lastFailMsg = error,
                    consecutiveFailures = newFailures,
                )
            }
        }
        persistMetrics(storeProvider())
        SourceHealthReporter.record(sourceId, "content", ok, 0L, httpCode, error)
    }

    // ── ActiveBases 镜像持久化与 24h TTL ──

    val ActiveBases = java.util.concurrent.ConcurrentHashMap<String, String>()
    internal val activeBaseTimes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun recordActiveBase(sourceId: String, base: String) {
        val now = System.currentTimeMillis()
        ActiveBases[sourceId] = base
        activeBaseTimes[sourceId] = now
        storeProvider()?.saveActiveBase(sourceId, base, now)
    }

    fun getActiveBase(src: Source): String? {
        val base = ActiveBases[src.id] ?: return null
        val time = activeBaseTimes[src.id] ?: 0L
        if (System.currentTimeMillis() - time > 24L * 3600 * 1000L) {
            ActiveBases.remove(src.id)
            activeBaseTimes.remove(src.id)
            return null
        }
        return if (src.bases.contains(base)) base else null
    }

    internal val failedUntil = ConcurrentHashMap<String, Long>()

    fun isBlacklisted(sourceId: String): Boolean {
        val until = failedUntil[sourceId] ?: return false
        if (System.currentTimeMillis() > until) {
            failedUntil.remove(sourceId)
            return false
        }
        return true
    }

    fun remainingCooldownSec(sourceId: String): Long {
        val until = failedUntil[sourceId] ?: return 0L
        val leftMs = until - System.currentTimeMillis()
        if (leftMs <= 0L) {
            failedUntil.remove(sourceId)
            return 0L
        }
        return (leftMs + 999L) / 1000L
    }

    fun markFailed(sourceId: String, durationMs: Long) {
        val until = System.currentTimeMillis() + durationMs
        failedUntil[sourceId] = until
    }

    internal fun clearFailureStateForTest(sourceId: String) {
        failedUntil.remove(sourceId)
        sourceMetrics.remove(sourceId)
    }

}
