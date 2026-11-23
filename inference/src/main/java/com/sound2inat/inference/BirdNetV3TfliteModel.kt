package com.sound2inat.inference

import com.sound2inat.modelmanager.LabelsFormat
import com.sound2inat.modelmanager.ModelIds
import java.io.File

/**
 * BirdNET+ V3.0 raw-audio TFLite wrapper.
 *
 * Input: `[1, N]` float32 mono PCM at 32 kHz in `[-1, 1]` (spectrogram is
 * computed inside the model); we feed 3 s = 96 000 samples. Windows at any
 * other rate (live recording runs at 48 kHz) are resampled here.
 * Outputs: `[1, labels]` scores — already 0–1, multi-label, no sigmoid or
 * softmax — and `[1, 1280]` embeddings; export order varies, so the scores
 * tensor is found by shape.
 *
 * Two threads: on a Snapdragon 732G a window takes 210 ms at 2 threads vs
 * 190 ms at 4, so the extra cores are not worth taking from the UI. The GPU
 * delegate never applies (dynamic input), so it is not attempted.
 *
 * NOT thread-safe — callers must serialise calls per instance.
 */
class BirdNetV3TfliteModel(
    private val factory: InterpreterFactory,
    private val threads: Int = 2,
) : BioacousticModel {

    override val modelId: String = ModelIds.BIRDNET
    override val modelVersion: String = "3.0.1"
    override val expectedSampleRateHz: Int = SAMPLE_RATE_HZ
    override val windowMs: Long = 3_000L

    private var interp: InterpreterApi? = null
    private var labels: List<Label> = emptyList()

    /** (path, length, mtime) of the parsed labels: every recording start reloads, the 8 MB CSV is parsed once. */
    private var labelsKey: Triple<String, Long, Long>? = null
    private var scoresTensorIndex: Int = -1

    override suspend fun load(modelFile: File, labelsFile: File) {
        close()
        val i = factory.create(modelFile, threads, allowDelegate = false)
        interp = i
        val key = Triple(labelsFile.absolutePath, labelsFile.length(), labelsFile.lastModified())
        if (key != labelsKey) {
            labels = Labels.load(labelsFile, LabelsFormat.BirdNetV3Csv)
            labelsKey = key
        }
        scoresTensorIndex = (0 until i.outputTensorCount)
            .firstOrNull { idx -> i.getOutputShape(idx).contentEquals(intArrayOf(1, labels.size)) }
            ?: error("BirdNET V3 has no output tensor matching [1, ${labels.size}]")
    }

    @Suppress("LongParameterList")
    override suspend fun predict(
        pcmFloat32: FloatArray,
        sampleRateHz: Int,
        latitude: Double?,
        longitude: Double?,
        observedAtMillis: Long,
        windowStartMs: Long,
        windowEndMs: Long,
    ): List<WindowPrediction> {
        val i = interp ?: error("Model not loaded")
        val samples = Resampler.resample(pcmFloat32, sampleRateHz, SAMPLE_RATE_HZ)
        val scoresBuf = arrayOf(FloatArray(labels.size))
        i.runForMultipleOutputs(arrayOf(samples), mapOf(scoresTensorIndex to scoresBuf))
        val scores = scoresBuf[0]
        return scores.indices
            .filter { scores[it] >= PREDICTION_FLOOR && labels[it].isSpecies }
            .sortedByDescending { scores[it] }
            .map { k ->
                WindowPrediction(
                    startMs = windowStartMs,
                    endMs = windowEndMs,
                    taxonScientificName = labels[k].scientificName,
                    taxonCommonName = labels[k].commonName,
                    confidence = scores[k],
                    source = modelId,
                )
            }
    }

    override fun newInstance(): BioacousticModel = BirdNetV3TfliteModel(factory, threads)

    override fun close() {
        interp?.close()
        interp = null
    }

    private companion object {
        const val SAMPLE_RATE_HZ = 32_000
        const val PREDICTION_FLOOR = 0.01f
    }
}
