package com.sound2inat.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectrogramPngRendererTest {

    private val sampleRate = 48_000
    private val toneBin = 85 // 3984 Hz: exactly on a bin of the 1024-point FFT
    private val toneHz = toneBin * sampleRate / 1024.0

    private fun tone(amplitude: Double) =
        FloatArray(sampleRate) { i -> (amplitude * sin(2.0 * PI * toneHz * i / sampleRate)).toFloat() }

    private fun render(samples: FloatArray, gainDb: Float = 0f) =
        SpectrogramPngRenderer.render(samples, sampleRate, SpectrogramPalette.INK, gainDb)

    @Test
    fun `plane covers 0 to 11 kHz linearly`() {
        assertThat(render(tone(0.1)).displayPlane.height).isEqualTo(236)
    }

    @Test
    fun `tone at -20 dB renders ink 0_8 on its row and stays pale far away`() {
        val plane = render(tone(0.1)).displayPlane
        val x = plane.width / 2
        assertThat(plane.values[toneBin][x]).isWithin(0.01f).of(0.8f)
        assertThat(plane.values[200][x]).isLessThan(0.1f)
    }

    @Test
    fun `gain shifts the whole scale`() {
        val quiet = tone(0.01) // -40 dB
        val x = render(quiet).displayPlane.width / 2
        assertThat(render(quiet).displayPlane.values[toneBin][x]).isWithin(0.01f).of(0.6f)
        assertThat(render(quiet, gainDb = 20f).displayPlane.values[toneBin][x]).isWithin(0.01f).of(0.8f)
    }

    @Test
    fun `silence is white and full scale is black in the ink palette`() {
        val silent = render(FloatArray(sampleRate)).preview
        assertThat(silent.argb.all { it == -1 }).isTrue() // 0xFFFFFFFF

        val loud = SpectrogramDisplayPlane(width = 1, height = 1, values = arrayOf(floatArrayOf(1f)))
        assertThat(SpectrogramPngRenderer.colorize(loud, SpectrogramPalette.INK).argb.single())
            .isEqualTo(-16777216) // 0xFF000000
    }
}
