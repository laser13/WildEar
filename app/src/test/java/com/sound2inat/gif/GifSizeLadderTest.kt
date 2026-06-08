package com.sound2inat.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GifSizeLadderTest {
    @Test
    fun `ladder starts at best quality`() {
        assertThat(GifSizeLadder.steps.first()).isEqualTo(GifParams(fps = 12, sizePx = 500))
    }

    @Test
    fun `ladder degrades fps before resolution and ends small`() {
        val steps = GifSizeLadder.steps
        assertThat(steps).containsExactly(
            GifParams(12, 500),
            GifParams(10, 500),
            GifParams(8, 500),
            GifParams(8, 440),
            GifParams(8, 380),
            GifParams(8, 320),
        ).inOrder()
    }

    @Test
    fun `next returns following step or null at the floor`() {
        assertThat(GifSizeLadder.next(GifParams(12, 500))).isEqualTo(GifParams(10, 500))
        assertThat(GifSizeLadder.next(GifParams(8, 320))).isNull()
    }
}
