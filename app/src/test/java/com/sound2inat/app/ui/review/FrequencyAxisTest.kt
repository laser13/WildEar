package com.sound2inat.app.ui.review

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FrequencyAxisTest {

    @Test
    fun `axis ticks are linear between 0 and 11 kHz`() {
        assertThat(axisTickFromMax(0, 11_025, 0f)).isEqualTo(11_025)
        assertThat(axisTickFromMax(0, 11_025, 0.5f)).isEqualTo(5_512)
        assertThat(axisTickFromMax(0, 11_025, 0.75f)).isEqualTo(2_756)
        assertThat(axisTickFromMax(0, 11_025, 1f)).isEqualTo(0)
    }
}
