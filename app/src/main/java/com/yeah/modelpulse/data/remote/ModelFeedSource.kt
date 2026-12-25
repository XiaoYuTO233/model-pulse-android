package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.RawObservation

data class FeedFetchContext(
    val etag: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
)

sealed interface FeedFetchResult {
    data class Success(
        val observations: List<RawObservation>,
        val newEtag: String? = null,
    ) : FeedFetchResult

    /** 服务器返回 304 Not Modified，直接复用本地既有观测。 */
    data object NotModified : FeedFetchResult
}

interface ModelFeedSource {
    val id: String
    val displayName: String
    suspend fun fetch(context: FeedFetchContext): FeedFetchResult
}
