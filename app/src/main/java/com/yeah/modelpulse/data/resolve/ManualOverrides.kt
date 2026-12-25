package com.yeah.modelpulse.data.resolve

/**
 * 少量特殊命名的手动覆盖映射。
 * 当某个源的命名与其它源无法通过通用结构化键自动对齐时，在此补充。
 */
object ManualOverrides {
    /** `(vendorId, structuredKey)` -> 目标规范 `structuredKey` */
    private val keyRedirects: Map<Pair<String, String>, String> = mapOf(
        // 预留：随着金标准回归测试发现特例时在此追加
    )

    fun canonicalKey(vendorId: String, structuredKey: String): String =
        keyRedirects[vendorId to structuredKey] ?: structuredKey
}
