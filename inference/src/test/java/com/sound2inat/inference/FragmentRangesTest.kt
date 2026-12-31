package com.sound2inat.inference

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FragmentRangesTest {

    @Test
    fun `confidence survives a round trip`() {
        val ranges = listOf(FragmentRange(0L, 3_000L, 0.935f), FragmentRange(1_500L, 4_500L, 0.25f))

        assertThat(FragmentRanges.decode(FragmentRanges.encode(ranges))).isEqualTo(ranges)
    }

    @Test
    fun `ranges stored without confidence still decode`() {
        assertThat(FragmentRanges.decode("0:3000,1500:4500:0.5"))
            .containsExactly(FragmentRange(0L, 3_000L, null), FragmentRange(1_500L, 4_500L, 0.5f)).inOrder()
    }

    @Test
    fun `malformed tokens are skipped`() {
        assertThat(FragmentRanges.decode("0:3000:0.5,abc,5:,1:2:x,1:2:3:4"))
            .containsExactly(FragmentRange(0L, 3_000L, 0.5f))
    }
}
