package com.sound2inat.app.ui.photos

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GifEditorWindowTest {
    @Test
    fun `window length is capped at clip length`() {
        assertThat(gifWindowMs(clipMs = 4_000L, defaultMs = 6_000L)).isEqualTo(4_000L)
        assertThat(gifWindowMs(clipMs = 9_000L, defaultMs = 6_000L)).isEqualTo(6_000L)
    }

    @Test
    fun `start is clamped so the window stays inside the clip`() {
        // clip 9s, window 6s -> max start 3s
        assertThat(clampWindowStart(startMs = 5_000L, clipMs = 9_000L, windowMs = 6_000L)).isEqualTo(3_000L)
        assertThat(clampWindowStart(startMs = -100L, clipMs = 9_000L, windowMs = 6_000L)).isEqualTo(0L)
        assertThat(clampWindowStart(startMs = 1_000L, clipMs = 9_000L, windowMs = 6_000L)).isEqualTo(1_000L)
    }
}
