package com.sound2inat.gif

import android.graphics.Bitmap
import android.graphics.Color
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@Config(sdk = [33])
@RunWith(RobolectricTestRunner::class)
class GifEncoderTest {

    private fun solidBitmap(color: Int, size: Int = 8): Bitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test
    fun `AnimatedGifEncoder writes a valid GIF89a with all frames and loop`() {
        val out = ByteArrayOutputStream()
        val enc = AnimatedGifEncoder()
        assertThat(enc.start(out)).isTrue()
        enc.setRepeat(0)
        enc.setFrameRate(10f)
        assertThat(enc.addFrame(solidBitmap(Color.RED))).isTrue()
        assertThat(enc.addFrame(solidBitmap(Color.GREEN))).isTrue()
        assertThat(enc.addFrame(solidBitmap(Color.BLUE))).isTrue()
        assertThat(enc.finish()).isTrue()

        val bytes = out.toByteArray()
        // Header
        assertThat(String(bytes, 0, 6, Charsets.US_ASCII)).isEqualTo("GIF89a")
        // Trailer
        assertThat(bytes.last()).isEqualTo(0x3b.toByte())
        // NETSCAPE loop extension present
        assertThat(String(bytes, Charsets.ISO_8859_1)).contains("NETSCAPE2.0")
    }

    @Test
    fun `more frames produce a strictly larger stream`() {
        // Reliable frame-count proxy: counting the 0x2C image-separator byte is NOT safe
        // (it can appear inside LZW data). Instead assert that adding frames grows the file.
        fun encodeN(n: Int): Int {
            val out = ByteArrayOutputStream()
            val enc = AnimatedGifEncoder()
            enc.start(out)
            enc.setRepeat(0)
            enc.setFrameRate(10f)
            repeat(n) { i -> enc.addFrame(solidBitmap(if (i % 2 == 0) Color.RED else Color.BLUE)) }
            enc.finish()
            return out.size()
        }
        assertThat(encodeN(3)).isGreaterThan(encodeN(1))
    }

    /** Test frame source: solid red frames (fast, via eraseColor); fixed upright dimensions. */
    private fun solidSource(size: Pair<Int, Int>): (String) -> GifFrameSource = {
        object : GifFrameSource {
            override fun frameSize() = size
            override fun frameAt(timeUs: Long, targetW: Int, targetH: Int): Bitmap =
                Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            override fun close() = Unit // no resource to release in the fake
        }
    }

    /** Test frame source: deterministic high-entropy noise (defeats LZW compression). */
    private fun noiseSource(size: Pair<Int, Int>): (String) -> GifFrameSource = {
        object : GifFrameSource {
            override fun frameSize() = size
            override fun frameAt(timeUs: Long, targetW: Int, targetH: Int): Bitmap =
                Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).apply {
                    for (x in 0 until width) for (y in 0 until height) setPixel(x, y, x * 31 + y * 17)
                }
            override fun close() = Unit // no resource to release in the fake
        }
    }

    @Test
    fun `GifEncoder crops square, encodes window frames, and respects size cap via ladder`() = kotlinx.coroutines.test.runTest {
        val tmp = java.io.File.createTempFile("out", ".gif")
        val enc = GifEncoder(
            openFrameSource = solidSource(1000 to 600),
            ioDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(),
        )
        val req = GifRequest(
            videoPath = "ignored-by-fake",
            startMs = 0L,
            windowMs = 1000L, // 1s
            cropLeftPx = 200,
            cropTopPx = 100,
            cropSizePx = 200,
        )
        val result = enc.encode(req, tmp, maxBytes = 10_000_000L)

        assertThat(result.file.length()).isGreaterThan(0L)
        assertThat(result.file.length()).isAtMost(10_000_000L)
        assertThat(result.params.sizePx).isEqualTo(500) // fit on first try (solid colour)
        assertThat(String(result.file.readBytes(), Charsets.US_ASCII).take(6)).isEqualTo("GIF89a")
    }

    @Test
    fun `GifEncoder throws when even the floor exceeds the cap`() = kotlinx.coroutines.test.runTest {
        val tmp = java.io.File.createTempFile("out2", ".gif")
        val enc = GifEncoder(
            // High-entropy noise so frames never compress under an absurdly tiny cap.
            openFrameSource = noiseSource(500 to 500),
            ioDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(),
        )
        val req = GifRequest("x", 0L, 1000L, 0, 0, 500)
        var thrown = false
        try {
            enc.encode(req, tmp, maxBytes = 10L) // impossibly small
        } catch (e: GifTooLargeException) { thrown = true }
        assertThat(thrown).isTrue()
    }

    /**
     * Verifies that if [GifFrameSource.frameAt] throws [CancellationException] (simulating
     * coroutine cancellation mid-encode), the partial output file is deleted and the exception
     * propagates to the caller.
     *
     * Strategy: a fake source throws CancellationException on the second frame. This is
     * deterministic — the encoder always attempts at least two frames for a 1s window — so
     * the test is stable and not flaky.
     */
    @Test
    fun `GifEncoder deletes partial file and propagates CancellationException on cancellation`() = runTest {
        val tmp = java.io.File.createTempFile("out_cancel", ".gif")
        var frameCallCount = 0
        val cancellingSource: (String) -> GifFrameSource = {
            object : GifFrameSource {
                override fun frameSize() = 200 to 200
                override fun frameAt(timeUs: Long, targetW: Int, targetH: Int): Bitmap? {
                    frameCallCount++
                    if (frameCallCount >= 2) throw CancellationException("test cancellation")
                    return Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        .apply { eraseColor(Color.RED) }
                }
                override fun close() = Unit
            }
        }
        val enc = GifEncoder(
            openFrameSource = cancellingSource,
            ioDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(),
        )
        var caughtCancellation = false
        try {
            enc.encode(GifRequest("x", 0L, 1000L, 0, 0, 200), tmp, maxBytes = 10_000_000L)
        } catch (e: CancellationException) {
            caughtCancellation = true
        }
        assertThat(caughtCancellation).isTrue()
        assertThat(tmp.exists()).isFalse()
    }

    @Test
    fun `GifEncoder fails when fewer than two frames decode`() = kotlinx.coroutines.test.runTest {
        val tmp = java.io.File.createTempFile("out3", ".gif")
        val emptySource: (String) -> GifFrameSource = {
            object : GifFrameSource {
                override fun frameSize() = 500 to 500
                override fun frameAt(timeUs: Long, targetW: Int, targetH: Int): Bitmap? = null // never decodes
                override fun close() = Unit // no resource to release in the fake
            }
        }
        val enc =
            GifEncoder(openFrameSource = emptySource, ioDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher())
        var thrown = false
        try {
            enc.encode(GifRequest("x", 0L, 1000L, 0, 0, 500), tmp, maxBytes = 10_000_000L)
        } catch (e: GifEncodeException) { thrown = true }
        assertThat(thrown).isTrue()
        assertThat(tmp.exists()).isFalse()
    }
}
