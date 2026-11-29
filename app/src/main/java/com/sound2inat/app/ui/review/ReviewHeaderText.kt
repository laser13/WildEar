package com.sound2inat.app.ui.review

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ReviewHeaderText(
    val titleLine: String,
    val subtitleLine: String,
)

/** Short local date and time (the Home screen shows local time too) and bare coordinates. */
fun reviewHeaderText(
    recordedAtUtcMs: Long,
    latitude: Double?,
    longitude: Double?,
    zone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): ReviewHeaderText {
    val timestamp = SimpleDateFormat("d MMM, HH:mm", locale).apply {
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
