package com.storm.shijuan.data.source.novel

import com.storm.shijuan.data.model.Book

/** 书源运行状态分类 */
enum class SourceStatus(val label: String) {
    NORMAL("正常"),
    ACCESS_RESTRICTED("访问受限"),    // 403, Cloudflare 质询, WAF
    NEEDS_LOGIN("需要登录"),          // VIP, 401, 会话失效
    SITE_ERROR("站点异常"),           // 404, 500, 502, 504, SSL 证书失效
    RULE_INVALID("规则失效"),         // 页面拉取成功但规则提取 0 本
    UNVERIFIED("未验证"),
}

/** 单次搜索某书源的结果 */
data class SourceResult(
    val sourceId: String,
    val sourceName: String,
    val ok: Boolean,
    val books: List<Book> = emptyList(),
    val error: String = "",
    val ms: Long = 0,
    val status: SourceStatus = if (ok) SourceStatus.NORMAL else SourceStatus.UNVERIFIED,
    val httpCode: Int = 0,
) {
    val count: Int get() = books.size
}

data class SourceHealthMetrics(
    val sourceId: String,
    val totalRequests: Int = 0,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastSuccessMs: Long = 0L,
    val lastFailMs: Long = 0L,
    val lastFailStatus: SourceStatus = SourceStatus.UNVERIFIED,
    val lastFailHttpCode: Int = 0,
    val lastFailMsg: String = "",
    val searchTotal: Int = 0,
    val searchSuccess: Int = 0,
    val tocTotal: Int = 0,
    val tocSuccess: Int = 0,
    val contentTotal: Int = 0,
    val contentSuccess: Int = 0,
    val lastResult: SourceResult? = null,
) {
    val overallSuccessRate: Float get() = if (totalRequests > 0) successCount.toFloat() / totalRequests else 0f
    val searchSuccessRate: Float get() = if (searchTotal > 0) searchSuccess.toFloat() / searchTotal else 0f
    val tocSuccessRate: Float get() = if (tocTotal > 0) tocSuccess.toFloat() / tocTotal else 0f
    val contentSuccessRate: Float get() = if (contentTotal > 0) contentSuccess.toFloat() / contentTotal else 0f
}

data class DeepHealthResult(
    val ok: Boolean,
    val detail: String,
    val status: SourceStatus = if (ok) SourceStatus.NORMAL else SourceStatus.UNVERIFIED,
    val httpCode: Int = 0,
)
