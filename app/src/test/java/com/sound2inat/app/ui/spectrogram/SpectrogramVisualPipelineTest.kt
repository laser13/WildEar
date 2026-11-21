package com.sound2inat.app.ui.spectrogram

import com.google.common.truth.Truth.assertThat
import com.sound2inat.audio.SpectrogramVisualPipeline
import org.junit.Test
import kotlin.math.pow

class SpectrogramVisualPipelineTest {

    @Test
    fun `logBinDown ignores bins below configured minimum frequency`() {
        val src = FloatArray(1025)
        src[4] = 100f // about 94 Hz for 2048-point FFT at 48 kHz
        src[43] = 20f // about 1 kHz

        val out = SpectrogramVisualPipeline.logBinDown(
            src = src,
            outBins = 32,
            sampleRateHz = 48_000,
            minFrequencyHz = 600,
            maxFrequencyHz = 10_000,
        )

        assertThat(out.max()).isEqualTo(20f)
    }

    @Test
    fun `display curve applies gate range and gamma`() {
        assertThat(
            SpectrogramVisualPipeline.displayValue(
                dbAboveFloor = 6f,
                gateDb = 6f,
                displayRangeDb = 30f,
                gamma = 1.5f,
            ),
        ).isEqualTo(0f)
        assertThat(
            SpectrogramVisualPipeline.displayValue(
                dbAboveFloor = 18f,
                gateDb = 6f,
                displayRangeDb = 30f,
                gamma = 1.5f,
            ),
        ).isWithin(1e-5f).of((12f / 30f).pow(1.5f))
    }

    @Test
    fun `absoluteInk maps the floor to 0, 0 dB to 1 and is linear between`() {
        assertThat(SpectrogramVisualPipeline.absoluteInk(-100f, floorDb = -100f)).isEqualTo(0f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(-120f, floorDb = -100f)).isEqualTo(0f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(-50f, floorDb = -100f)).isWithin(1e-6f).of(0.5f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(0f, floorDb = -100f)).isEqualTo(1f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(6f, floorDb = -100f)).isEqualTo(1f)
    }

    @Test
    fun `binCountUpTo keeps 0 to 11025 Hz of a 1024-point FFT at 48 kHz`() {
        assertThat(SpectrogramVisualPipeline.binCountUpTo(11_025, fftSize = 1024, sampleRateHz = 48_000))
            .isEqualTo(236)
        // never more than the FFT has
        assertThat(SpectrogramVisualPipeline.binCountUpTo(30_000, fftSize = 1024, sampleRateHz = 48_000))
            .isEqualTo(513)
    }
}
