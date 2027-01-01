package com.sound2inat.inference

import android.util.Log
import com.sound2inat.audio.WavWindowReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Slices a mono 16-bit WAV into fixed windows hopped by [hopSeconds] and calls [model] per window.
 *
 * Windows are streamed from disk, so memory holds one window (≈ 288 KB for 3 s at 48 kHz) instead
 * of the whole recording, which would not fit the heap for an hour-long file.
 *
 * [run] closes the model it receives. TFLite implementations are safe to double-close
 * (null-guard on interpreter), so callers with their own finally-block close do not need to change.
 */
class InferenceRunner(
    private val model: BioacousticModel,
    private val hopSeconds: Float = 1f,
) {
    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress

    suspend fun run(
        wavFile: File,
        latitude: Double?,
        longitude: Double?,
        observedAtMillis: Long,
    ): List<WindowPrediction> {
        _progress.value = 0f
        try {
            return WavWindowReader.open(wavFile).use { reader ->
                val plan = buildPlan(reader, model.expectedSampleRateHz, model.windowMs)
                Log.d(
                    "InferenceTiming",
                    "${model.modelId}: streaming plan — nativeRate=${plan.nativeRate} " +
                        "totalNative=${plan.totalNativeSamples} resampledLen=${plan.resampledLen} " +
                        "frames=${plan.frames} win=${plan.win} hop=${plan.hop} " +
                        "targetRate=${model.expectedSampleRateHz}",
                )
                if (plan.frames == 0) {
                    _progress.value = 1f
                    emptyList()
                } else {
                    processFrames(reader, plan, latitude, longitude, observedAtMillis)
                }
            }
        } finally {
            model.close()
        }
    }

    /**
     * Builds slicing parameters consistent with the legacy full-file path: the
     * resampled-domain length is computed via the same formula [Resampler.resample]
     * would have produced for the entire native buffer, then `win`/`hop` and
     * `frames` are derived on top.
     */
    private fun buildPlan(
        reader: WavWindowReader,
        targetRate: Int,
        modelWindowMs: Long,
    ): SlicePlan {
        val windowSeconds = modelWindowMs / MS_PER_SECOND
        val win = (windowSeconds * targetRate).toInt()
        val hop = (hopSeconds * targetRate).toInt()
        require(win > 0 && hop > 0) { "Invalid window/hop: win=$win hop=$hop" }

        val nativeRate = reader.sampleRate
        val totalNative = reader.totalSamples
        val resampledLen = if (nativeRate == targetRate || totalNative < 2) {
            totalNative
        } else {
            // Mirror Resampler.resample's outLen formula exactly:
            // outLen = floor((input.size - 1) / ratio) + 1, ratio = inRate / outRate
            val ratio = nativeRate.toDouble() / targetRate.toDouble()
            ((totalNative - 1).toDouble() / ratio).toInt() + 1
        }
        val frames = if (resampledLen < win) 0 else 1 + (resampledLen - win) / hop
        return SlicePlan(
            nativeRate = nativeRate,
            totalNativeSamples = totalNative,
            resampledLen = resampledLen,
            win = win,
            hop = hop,
            frames = frames,
        )
    }

    private suspend fun processFrames(
        reader: WavWindowReader,
        plan: SlicePlan,
        latitude: Double?,
        longitude: Double?,
        observedAtMillis: Long,
    ): List<WindowPrediction> {
        val out = ArrayList<WindowPrediction>(plan.frames * EXPECTED_PREDICTIONS_PER_FRAME)
        val targetRate = model.expectedSampleRateHz
        val ratio = if (plan.nativeRate == targetRate) 1.0 else plan.nativeRate.toDouble() / targetRate.toDouble()
        val loopStart = System.currentTimeMillis()
        var batchStart = loopStart
        for (f in 0 until plan.frames) {
            val s = f * plan.hop
            out += model.predict(
                pcmFloat32 = StreamingResampler.readResampledWindow(reader, ratio, s, plan.win),
                sampleRateHz = targetRate,
                latitude = latitude,
                longitude = longitude,
                observedAtMillis = observedAtMillis,
                windowStartMs = (s.toLong() * MS_PER_SECOND_LONG) / targetRate,
                windowEndMs = ((s + plan.win).toLong() * MS_PER_SECOND_LONG) / targetRate,
            )
            _progress.value = (f + 1).toFloat() / plan.frames
            if (f == 0 || (f + 1) % BATCH_LOG_INTERVAL == 0 || f == plan.frames - 1) {
                val now = System.currentTimeMillis()
                Log.d(
                    "InferenceTiming",
                    "${model.modelId}: window ${f + 1}/${plan.frames} " +
                        "${now - batchStart}ms batch / ${now - loopStart}ms total",
                )
                batchStart = now
            }
        }
        return out
    }

    private data class SlicePlan(
        val nativeRate: Int,
        val totalNativeSamples: Int,
        val resampledLen: Int,
        val win: Int,
        val hop: Int,
        val frames: Int,
    )

    private companion object {
        const val MS_PER_SECOND = 1_000f
        const val MS_PER_SECOND_LONG = 1_000L
        const val BATCH_LOG_INTERVAL = 50
        const val EXPECTED_PREDICTIONS_PER_FRAME = 5
    }
}
