package com.sound2inat.gif

/** Output knobs for a GIF render. [sizePx] is the square side in pixels. */
data class GifParams(val fps: Int, val sizePx: Int)

/**
 * Quality step-down used to keep a GIF under the iNaturalist 20 MB limit. We drop frame rate
 * first (cheap, preserves framing), then resolution. [next] returns null at the floor.
 */
object GifSizeLadder {
    val steps: List<GifParams> = listOf(
        GifParams(fps = 12, sizePx = 500),
        GifParams(fps = 10, sizePx = 500),
        GifParams(fps = 8, sizePx = 500),
        GifParams(fps = 8, sizePx = 440),
        GifParams(fps = 8, sizePx = 380),
        GifParams(fps = 8, sizePx = 320),
    )

    fun next(current: GifParams): GifParams? {
        val i = steps.indexOf(current)
        return if (i in 0 until steps.lastIndex) steps[i + 1] else null
    }
}
