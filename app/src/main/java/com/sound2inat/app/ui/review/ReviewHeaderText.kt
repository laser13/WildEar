package com.sound2inat.app.ui.review

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ReviewHeaderText(
    val titleLine: String,
    val subtitleLine: String,
)

/** Short local date and time (year only when it is not this year) and bare coordinates. */
fun reviewHeaderText(
    recordedAtUtcMs: Long,
    latitude: Double?,
    longitude: Double?,
    zone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
    nowUtcMs: Long = System.currentTimeMillis(),
): ReviewHeaderText {
    val year = SimpleDateFormat("yyyy", locale).apply { timeZone = zone }
    val sameYear = year.format(Date(recordedAtUtcMs)) == year.format(Date(nowUtcMs))
    val timestamp = SimpleDateFormat(if (sameYear) "d MMM, HH:mm" else "d MMM yyyy, HH:mm", locale).apply {
        timeZone = zone
    }.format(Date(recordedAtUtcMs))
    val subtitle = if (latitude != null && longitude != null) {
        String.format(Locale.US, "%.4f, %.4f", latitude, longitude)
    } else {
        "Location unavailable"
    }
    return ReviewHeaderText(
        titleLine = timestamp,
        subtitleLine = subtitle,
    )
}
