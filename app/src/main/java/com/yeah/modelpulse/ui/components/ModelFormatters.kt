package com.yeah.modelpulse.ui.components

import com.yeah.modelpulse.data.resolve.DatePrecision
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object ModelFormatters {
    private val dateOnlyFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.CHINA)
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.CHINA)

    fun formatRelative(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diffSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60 -> "刚刚"
            diffSec < 3600 -> "${diffSec / 60} 分钟前"
            diffSec < 86400 -> "${diffSec / 3600} 小时前"
            diffSec < 30 * 86400 -> "${diffSec / 86400} 天前"
            else -> formatDate(timestampMs, DatePrecision.DAY)
        }
    }

    fun formatDate(timestampMs: Long, precision: String): String {
        val zdt = Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
        return if (precision == DatePrecision.DAY) dateOnlyFmt.format(zdt) else dateTimeFmt.format(zdt)
    }

    fun formatModelTimestamp(timestampMs: Long, precision: String, nowMs: Long = System.currentTimeMillis()): String {
        val exact = formatDate(timestampMs, precision)
        val diffDays = (nowMs - timestampMs) / (24L * 3600 * 1000)
        return if (precision == DatePrecision.SECOND && diffDays in 0..7) {
            "${formatRelative(timestampMs, nowMs)} · $exact"
        } else {
            exact
        }
    }

    fun formatContext(tokens: Int?): String? {
        if (tokens == null || tokens <= 0) return null
        return when {
            tokens >= 1_000_000 -> {
                val m = tokens / 1_000_000.0
                if (m % 1.0 == 0.0) "${m.toInt()}M" else String.format(Locale.US, "%.1fM", m)
            }
            tokens >= 1_000 -> "${tokens / 1_000}K"
            else -> tokens.toString()
        }
    }

    fun formatPricePair(inputPerM: Double?, outputPerM: Double?): String? {
        if (inputPerM == null && outputPerM == null) return null
        if ((inputPerM ?: 0.0) == 0.0 && (outputPerM ?: 0.0) == 0.0) return "免费"
        fun fmt(v: Double?): String = when {
            v == null -> "—"
            v == 0.0 -> "\$0"
            v < 0.01 -> String.format(Locale.US, "\$%.4f", v)
            v < 1.0 -> String.format(Locale.US, "\$%.2f", v)
            else -> String.format(Locale.US, "\$%.2f", v)
        }
        return "${fmt(inputPerM)}/${fmt(outputPerM)}"
    }

    fun capabilityLabelZh(cap: String): String = when (cap.lowercase()) {
        "reasoning" -> "推理"
        "vision" -> "视觉"
        "tools" -> "工具调用"
        "audio" -> "音频"
        "coding" -> "代码"
        "math" -> "数学"
        else -> cap
    }

    fun sourceLabel(source: String): String = when (source) {
        "openrouter" -> "OpenRouter"
        "models_dev" -> "models.dev"
        "timeline" -> "LLM-Timeline"
        "hf" -> "Hugging Face"
        else -> source
    }
}
