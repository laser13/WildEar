package com.sound2inat.audio

/**
 * Renders a whole recording the same way the live view draws it
 * ([SpectrogramVisualPipeline]), for the review screen and iNaturalist uploads.
 * [gainDb] shifts the dB scale before it is mapped to ink: positive is darker.
 * The result is a full-recording display plane plus a preview bitmap.
 *
 * Stateless / re-entrant — call sites can render concurrently.
 */
object SpectrogramPngRenderer {

    private const val WHITE_ARGB = -1 // 0xFFFFFFFF
    private const val BLACK_ARGB = -16777216 // 0xFF000000

    fun render(
        samples: FloatArray,
        sampleRateHz: Int,
        palette: SpectrogramPalette,
        gainDb: Float,
    ): RenderedSpectrogram = renderStreaming(sampleRateHz, palette, gainDb) { onBlock -> onBlock(samples) }

    /**
     * Feeds the STFT block-by-block instead of holding the whole decoded signal
     * in memory. [blockSource] is invoked once and must push every PCM block
     * (floats in ≈[-1,1]) into the provided callback, in order. Only the ink
     * plane (width × bins) is accumulated.
     */
    fun renderStreaming(
        sampleRateHz: Int,
        palette: SpectrogramPalette,
        gainDb: Float,
        blockSource: (onBlock: (FloatArray) -> Unit) -> Unit,
    ): RenderedSpectrogram {
        val spectrogram = SpectrogramVisualPipeline.newSpectrogram(sampleRateHz)
        val bins = SpectrogramVisualPipeline.binCount(sampleRateHz)
        val columns = ArrayList<FloatArray>()
        blockSource { block ->
            for (col in spectrogram.process(block)) {
                columns += FloatArray(bins) { i ->
                    SpectrogramVisualPipeline.absoluteInk(col[i] + gainDb, SpectrogramVisualPipeline.DB_FLOOR)
                }
            }
        }
        if (columns.isEmpty()) return RenderedSpectrogram(emptyDisplayPlane(), emptyPreview())

        val width = columns.size
        // values[y][x]: y = frequency bin (0 = lowest), x = time column.
        val values = Array(bins) { y -> FloatArray(width) { x -> columns[x][y] } }
        val plane = SpectrogramDisplayPlane(width = width, height = bins, values = values)
        return RenderedSpectrogram(plane, colorize(plane, palette))
    }

    /**
     * Re-colorizes an already-normalized [plane] with [palette]. Used by the
     * Compose layer when only the palette changes — no need to re-run STFT.
     */
    fun colorize(plane: SpectrogramDisplayPlane, palette: SpectrogramPalette): SpectrogramPreview {
        val lut = paletteLut(palette)
        val width = plane.width
        val height = plane.height
        if (width == 0 || height == 0) return emptyPreview()
        val argb = IntArray(width * height)
        // Bitmap orientation: row 0 = top of image = highest frequency.
        for (y in 0 until height) {
            val row = plane.values[height - 1 - y]
            val rowStart = y * width
            for (x in 0 until width) argb[rowStart + x] = SpectrogramColorMap.map(row[x], lut)
        }
        return SpectrogramPreview(width = width, height = height, argb = argb)
    }

    private fun paletteLut(palette: SpectrogramPalette): IntArray = when (palette) {
        SpectrogramPalette.INK -> SpectrogramColorMap.ink(WHITE_ARGB, BLACK_ARGB)
        SpectrogramPalette.VIRIDIS -> SpectrogramColorMap.viridis()
        SpectrogramPalette.MAGMA -> SpectrogramColorMap.magma()
        SpectrogramPalette.GRAY -> SpectrogramColorMap.gray()
    }

    private fun emptyDisplayPlane() = SpectrogramDisplayPlane(0, 0, emptyArray())
    private fun emptyPreview() = SpectrogramPreview(0, 0, IntArray(0))
}

data class RenderedSpectrogram(
    val displayPlane: SpectrogramDisplayPlane,
    val preview: SpectrogramPreview,
)
