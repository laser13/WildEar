package com.sound2inat.gif

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Square crop region in the *upright source frame* coordinate space (rotation already applied). */
data class GifRequest(
    val videoPath: String,
    val startMs: Long,
    val windowMs: Long,
    val cropLeftPx: Int,
    val cropTopPx: Int,
    val cropSizePx: Int,
)

data class GifResult(val file: File, val params: GifParams, val sizeBytes: Long)

class GifTooLargeException(val finalBytes: Long) :
    Exception("GIF still $finalBytes bytes at the smallest quality")

class GifEncodeException(message: String) : Exception(message)

/**
 * Owns frame access for the duration of [encode]. [frameSize] returns the UPRIGHT frame
 * dimensions (rotation already applied), and [frameAt] returns an upright, scaled frame near
 * timeUs (or null). Must be [close]d after use — GifEncoder does this in a `use {}`.
 */
interface GifFrameSource : Closeable {
    fun frameSize(): Pair<Int, Int>
    fun frameAt(timeUs: Long, targetW: Int, targetH: Int): Bitmap?
}

/**
 * Renders a square animated GIF from a window of a video. Frame access is injected via
 * [openFrameSource] so the whole pipeline is unit-testable without a real decoder. The source is
 * opened INSIDE [encode] (on [ioDispatcher]) and closed in a `use {}` — it is never owned by the UI,
 * so a screen leaving mid-encode cannot release the retriever out from under us.
 */
class GifEncoder(
    private val openFrameSource: (videoPath: String) -> GifFrameSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val newEncoder: () -> AnimatedGifEncoder = { AnimatedGifEncoder() },
) {
    suspend fun encode(req: GifRequest, target: File, maxBytes: Long): GifResult =
        withContext(ioDispatcher) {
            try {
                openFrameSource(req.videoPath).use { source ->
                    var params = GifSizeLadder.steps.first()
                    while (true) {
                        coroutineContext.ensureActive() // cooperative cancellation between re-encodes
                        val bytes = renderOnce(source, req, target, params)
                        if (bytes <= maxBytes) return@use GifResult(target, params, bytes)
                        val nextParams = GifSizeLadder.next(params)
                        if (nextParams == null) {
                            target.delete()
                            throw GifTooLargeException(bytes)
                        }
                        params = nextParams
                    }
                    @Suppress("UNREACHABLE_CODE")
                    error("unreachable")
                }
            } catch (e: CancellationException) {
                target.delete()
                throw e
            }
        }

    private suspend fun renderOnce(
        source: GifFrameSource,
        req: GifRequest,
        target: File,
        params: GifParams,
    ): Long {
        val frameCount = max(1, (req.windowMs / 1000.0 * params.fps).roundToInt())
        val (srcW, srcH) = source.frameSize()
        // Decode at a scale where the cropped square is at least params.sizePx on a side.
        val scale = params.sizePx.toFloat() / req.cropSizePx.toFloat()
        val decodeW = max(params.sizePx, (srcW * scale).roundToInt())
        val decodeH = max(params.sizePx, (srcH * scale).roundToInt())
        val cropLeft = (req.cropLeftPx * scale).roundToInt()
        val cropTop = (req.cropTopPx * scale).roundToInt()
        val cropSide = (req.cropSizePx * scale).roundToInt().coerceAtMost(minOf(decodeW, decodeH))

        var added = 0
        val enc = newEncoder()
        target.outputStream().use { os ->
            check(enc.start(os)) { "gif start failed" }
            enc.setRepeat(0)
            enc.setFrameRate(params.fps.toFloat())
            enc.setQuality(10)
            for (i in 0 until frameCount) {
                coroutineContext.ensureActive() // cancellable per frame
                val timeUs = (req.startMs + req.windowMs * i / frameCount) * 1000L
                val frame = source.frameAt(timeUs, decodeW, decodeH) ?: continue
                val square = safeCropSquare(frame, cropLeft, cropTop, cropSide)
                val scaled = Bitmap.createScaledBitmap(square, params.sizePx, params.sizePx, true)
                if (enc.addFrame(scaled)) added++
                if (scaled !== square) scaled.recycle()
                if (square !== frame) square.recycle()
                frame.recycle() // always release the decoded source frame
            }
            check(enc.finish()) { "gif finish failed" }
        }
        if (added < 2) {
            target.delete()
            throw GifEncodeException("decoded only $added frame(s); need at least 2")
        }
        return target.length()
    }

    private fun safeCropSquare(src: Bitmap, left: Int, top: Int, side: Int): Bitmap {
        val l = left.coerceIn(0, max(0, src.width - 1))
        val t = top.coerceIn(0, max(0, src.height - 1))
        val s = side.coerceAtMost(minOf(src.width - l, src.height - t)).coerceAtLeast(1)
        return Bitmap.createBitmap(src, l, t, s, s)
    }
}
