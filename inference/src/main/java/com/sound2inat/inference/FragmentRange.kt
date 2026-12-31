package com.sound2inat.inference

import kotlin.math.roundToInt

/** One model window that heard the species. [confidence] is null for windows stored without it. */
data class FragmentRange(val startMs: Long, val endMs: Long, val confidence: Float? = null)

/**
 * Serialises a list of [FragmentRange] to/from a compact string so it fits a
 * single SQLite TEXT column. Format: `"startMs:endMs[:confidence],…"`, confidence
 * rounded to three decimals.
 *
 * Empty / blank input parses to an empty list; malformed tokens are skipped
 * silently.
 */
object FragmentRanges {

    fun encode(ranges: List<FragmentRange>): String =
        ranges.joinToString(",") { r ->
            val confidence = r.confidence?.let { ":${(it * CONFIDENCE_SCALE).roundToInt() / CONFIDENCE_SCALE}" }
            "${r.startMs}:${r.endMs}${confidence.orEmpty()}"
        }

    fun decode(value: String?): List<FragmentRange> {
        if (value.isNullOrBlank()) return emptyList()
        return value.split(",").mapNotNull(::decodeToken)
    }

    @Suppress("ReturnCount")
    private fun decodeToken(token: String): FragmentRange? {
        val parts = token.split(':').map { it.trim() }
        if (parts.size !in 2..3) return null
        val start = parts[0].toLongOrNull() ?: return null
        val end = parts[1].toLongOrNull() ?: return null
        val confidence = parts.getOrNull(2)?.let { it.toFloatOrNull() ?: return null }
        return FragmentRange(start, end, confidence)
    }

    private const val CONFIDENCE_SCALE = 1000f
}
