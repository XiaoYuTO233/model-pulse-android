package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.RawObservation

data class FeedFetchContext(
    val etag: String? = null,
    val useMirror: Boolean = false,
    val customProxyPrefix: String = "",
    val nowMs: Long = System.currentTimeMillis(),
)

/** 若用户配置了自定义代理前缀，则拼接到原始 URL 前。 */
internal fun applyProxyPrefix(url: String, customProxyPrefix: String): String {
    val prefix = customProxyPrefix.trim()
    if (prefix.isEmpty()) return url
    return if (prefix.endsWith("/")) "$prefix$url" else "$prefix/$url"
}

sealed interface FeedFetchResult {
    data class Success(
        val observations: List<RawObservation>,
        val newEtag: String? = null,
        val warnings: List<String> = emptyList(),
    ) : FeedFetchResult

    /** 服务器返回 304 Not Modified，直接复用本地既有观测。 */
    data object NotModified : FeedFetchResult
}

interface ModelFeedSource {
    val id: String
    val displayName: String
    suspend fun fetch(context: FeedFetchContext): FeedFetchResult
}
