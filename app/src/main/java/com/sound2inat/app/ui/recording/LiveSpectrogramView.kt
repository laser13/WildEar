package com.sound2inat.app.ui.recording

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.sound2inat.audio.Spectrogram
import com.sound2inat.audio.SpectrogramColorMap
import com.sound2inat.audio.SpectrogramRingBuffer
import com.sound2inat.audio.SpectrogramVisualPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext

// Merlin's UI spectrogram is a 512-point frame / 256 hop at 22.05 kHz
// (ui_spectrogram.tflite). The same frame and hop durations at 48 kHz:
private const val FFT_SIZE = 1024 // 21 ms
private const val HOP_SIZE = 512 // 10.7 ms
private const val MAX_FREQUENCY_HZ = 11_025
private const val VISIBLE_SECONDS = 5
private const val DB_FLOOR = -100f
private const val WHITE = -1 // 0xFFFFFFFF
private const val BLACK = -16777216 // 0xFF000000

/**
 * Scrolling live sonogram drawn the way Merlin Sound ID draws it: absolute
 * amplitude in dB from -100 to 0 mapped linearly from white to black, linear
 * frequency axis 0–11 kHz, about five seconds on screen, no smoothing or
 * per-column normalisation. Always white, whatever the app theme.
 *
 * STFT and bitmap fill run on [Dispatchers.Default]; the UI thread only swaps
 * the finished bitmap.
 */
@Suppress("FunctionNaming")
@Composable
fun LiveSpectrogramView(
    audioBlocks: SharedFlow<FloatArray>,
    sampleRateHz: Int,
    modifier: Modifier = Modifier,
) {
    val lut = remember { SpectrogramColorMap.ink(WHITE, BLACK) }
    val width = VISIBLE_SECONDS * sampleRateHz / HOP_SIZE
    val bins = SpectrogramVisualPipeline.binCountUpTo(MAX_FREQUENCY_HZ, FFT_SIZE, sampleRateHz)

    val pixels = remember(sampleRateHz) { IntArray(width * bins) { WHITE } }
    val ring = remember(sampleRateHz) { SpectrogramRingBuffer(width, bins) }
    val spectrogram = remember(sampleRateHz) {
        Spectrogram(FFT_SIZE, HOP_SIZE, sampleRateHz, dbFloor = DB_FLOOR, amplitudeScale = true)
    }
    val inkColumn = remember(sampleRateHz) { FloatArray(bins) }
    val bitmaps = remember(sampleRateHz) {
        Array(2) { Bitmap.createBitmap(width, bins, Bitmap.Config.ARGB_8888) }
    }
    var imageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(audioBlocks, sampleRateHz) {
        var back = 0
        audioBlocks.collect { block ->
            val updated = withContext(Dispatchers.Default) {
                val columns = spectrogram.process(block)
                for (col in columns) {
                    for (i in 0 until bins) inkColumn[i] = SpectrogramVisualPipeline.absoluteInk(col[i], DB_FLOOR)
                    ring.append(inkColumn)
                }
                if (columns.isNotEmpty()) {
                    fillPixels(pixels, ring, width, bins, lut)
                    bitmaps[back].setPixels(pixels, 0, width, 0, 0, width, bins)
                }
                columns.isNotEmpty()
            }
            if (updated) {
                imageBitmap = bitmaps[back].asImageBitmap()
                back = 1 - back
            }
        }
    }

    imageBitmap?.let { img ->
        Image(
            bitmap = img,
            contentDescription = null,
            modifier = modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
    }
}

/** Newest column on the right, low frequencies at the bottom; empty space stays white. */
private fun fillPixels(out: IntArray, ring: SpectrogramRingBuffer, w: Int, h: Int, lut: IntArray) {
    val xOffset = w - ring.size
    for (x in 0 until ring.size) {
        val column = ring.column(x)
        val px = xOffset + x
        for (bin in 0 until h) out[(h - 1 - bin) * w + px] = SpectrogramColorMap.map(column[bin], lut)
    }
}
