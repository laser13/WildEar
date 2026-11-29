package com.sound2inat.app.ui.review

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class ReviewHeaderTextTest {

    @Test
    fun `short local date and time, coordinates without a prefix`() {
        // 2026-11-29 05:25 UTC is 07:25 in Nicosia (UTC+2), as the Home screen shows it.
        val header = reviewHeaderText(
            recordedAtUtcMs = 1_795_929_900_000L,
            latitude = 12.34567,
            longitude = -98.76543,
            zone = TimeZone.getTimeZone("Asia/Nicosia"),
            locale = Locale.US,
            nowUtcMs = 1_795_929_900_000L,
        )

        assertThat(header).isEqualTo(
            ReviewHeaderText(
                titleLine = "29 Nov, 07:25",
                subtitleLine = "12.3457, -98.7654",
            ),
        )
    }

    @Test
    fun `a recording from another year shows the year`() {
        val header = reviewHeaderText(
            recordedAtUtcMs = 1_795_929_900_000L - 365L * 24 * 3600 * 1000, // 2025-11-29 05:25 UTC
            latitude = null,
            longitude = null,
            zone = TimeZone.getTimeZone("Asia/Nicosia"),
            locale = Locale.US,
            nowUtcMs = 1_795_929_900_000L,
        )

        assertThat(header.titleLine).isEqualTo("29 Nov 2025, 07:25")
    }

    @Test
    fun `uses location unavailable fallback when coordinates are missing`() {
        val header = reviewHeaderText(
            recordedAtUtcMs = 0L,
            latitude = null,
            longitude = null,
        )

        assertThat(header.subtitleLine).isEqualTo("Location unavailable")
    }
}
