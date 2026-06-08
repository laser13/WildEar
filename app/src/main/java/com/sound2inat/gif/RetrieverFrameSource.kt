package com.sound2inat.gif

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever

/**
 * Opened by GifEncoder INSIDE encode() and closed in its `use {}` — NOT owned by any composable,
 * so leaving the screen mid-encode cannot release it early. [frameSize] returns UPRIGHT dimensions
 * (getScaledFrameAtTime already applies the video rotation, so we read the size from a real decoded
 * frame to bake rotation in rather than trusting the pre-rotation metadata width/height).
 */
class RetrieverFrameSource(videoPath: String) : GifFrameSource {
    private val r = MediaMetadataRetriever().apply { setDataSource(videoPath) }
    private val uprightSize: Pair<Int, Int> by lazy {
        // Decode the first frame to learn true UPRIGHT dims (rotation applied); fall back to metadata.
        val first = r.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        val w = first?.width
            ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0
        val h = first?.height
            ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0
        first?.recycle()
        w to h
    }

    override fun frameSize(): Pair<Int, Int> = uprightSize

    override fun frameAt(timeUs: Long, targetW: Int, targetH: Int): Bitmap? =
        r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, targetW, targetH)

    override fun close() = r.release()
}
