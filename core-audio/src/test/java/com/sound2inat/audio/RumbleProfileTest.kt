package com.sound2inat.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class RumbleProfileTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 10 s of a quiet 100 Hz tone, [factor] times louder at [hz] between 4 s and 6 s. */
    private fun recording(hz: Double, factor: Int): File {
        val rate = 48_000
        val samples = ShortArray(rate * 10) { i ->
            val t = i.toDouble() / rate
            val quiet = 100 * sin(2 * PI * 100.0 * t)
            val loud = if (t in 4.0..<6.0) 100 * factor * sin(2 * PI * hz * t) else 0.0
            (quiet + loud).toInt().toShort()
        }
        val file = tmp.newFile("rumble_$hz.wav")
        WavWriter(file, sampleRate = rate, channels = 1, bitsPerSample = 16).apply {
            open()
            writeShorts(samples, 0, samples.size)
            close()
        }
        return file
    }

    @Test
    fun `passing car stands out from the rest of the recording`() {
        val profile = RumbleProfile.of(recording(hz = 100.0, factor = 9))

        // 10 times the amplitude is 20 dB.
        assertThat(profile.excessDbAt(5_000L)).isWithin(0.5f).of(20f)
        assertThat(profile.excessDbAt(1_000L)).isWithin(0.5f).of(0f)
        assertThat(profile.excessDbAt(8_000L)).isWithin(0.5f).of(0f)
    }

    @Test
    fun `loud bird is not rumble`() {
        val profile = RumbleProfile.of(recording(hz = 4_000.0, factor = 50))

        assertThat(profile.excessDbAt(5_000L)).isLessThan(3f)
    }

    @Test
    fun `positions past the end have no rumble`() {
        assertThat(RumbleProfile.of(recording(hz = 100.0, factor = 9)).excessDbAt(60_000L)).isEqualTo(0f)
    }

    @Test
    fun `unreadable file has no rumble`() {
        assertThat(RumbleProfile.of(File(tmp.root, "missing.wav")).excessDbAt(0L)).isEqualTo(0f)
    }
}
