package com.sound2inat.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavHeaderRepairTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** A WAV as WavWriter leaves it after a crash: header still says 0 data bytes. */
    private fun staleWav(dataBytes: Int): File {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(48_000)
            putInt(96_000)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(0)
        }.array()
        return tmp.newFile().apply { writeBytes(header + ByteArray(dataBytes) { 1 }) }
    }

    private fun intAt(file: File, offset: Int): Int =
        ByteBuffer.wrap(file.readBytes(), offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    @Test
    fun `repairs sizes from the file length and returns the duration`() {
        val wav = staleWav(dataBytes = 96_000) // 1 s
        assertThat(WavWriter.repairHeader(wav)).isEqualTo(1_000L)
        assertThat(intAt(wav, 40)).isEqualTo(96_000)
        assertThat(intAt(wav, 4)).isEqualTo(96_036)
        assertThat(WavPcmReader.readHeader(wav).totalSamples).isEqualTo(48_000L)
    }

    @Test
    fun `a recording killed before the first periodic header patch is recoverable`() {
        val file = tmp.newFile()
        val writer = WavWriter(file, sampleRate = 48_000, channels = 1, bitsPerSample = 16)
        writer.open()
        writer.writeShorts(ShortArray(5 * 48_000) { 1 }, 0, 5 * 48_000) // 5 s, under the 10 s patch interval
        // no close(): the process died here

        val durationMs = WavWriter.repairHeader(file)
        assertThat(durationMs).isNotNull()
        assertThat(durationMs!!).isAtLeast(4_900L)
    }

    @Test
    fun `odd trailing byte is not counted`() {
        val wav = staleWav(dataBytes = 96_001)
        assertThat(WavWriter.repairHeader(wav)).isEqualTo(1_000L)
        assertThat(intAt(wav, 40)).isEqualTo(96_000)
    }

    @Test
    fun `header without audio or a non-WAV file is not repaired`() {
        assertThat(WavWriter.repairHeader(staleWav(dataBytes = 0))).isNull()
        val junk = tmp.newFile().apply { writeBytes(ByteArray(100) { 7 }) }
        assertThat(WavWriter.repairHeader(junk)).isNull()
        assertThat(junk.readBytes().all { it == 7.toByte() }).isTrue()
    }
}
