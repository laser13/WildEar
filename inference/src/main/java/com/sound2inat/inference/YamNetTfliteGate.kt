package com.sound2inat.inference

import com.sound2inat.modelmanager.ModelInstallState
import com.sound2inat.modelmanager.ModelManager
import com.sound2inat.modelmanager.YamNetV1
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * YAMNet-based biological gate. Resamples each window to 16 kHz, splits into
 * 0.975 s frames, runs YAMNet TFLite, and returns a [YamNetGateResult] with:
 *   - [YamNetGateResult.biologicalScore]: max bio class probability across frames
 *   - [YamNetGateResult.backgroundScore]: max noise class probability across frames
 *   - [YamNetGateResult.recommendation]: PASS if bio score >= threshold or no
 *     frame has an obvious noise top-1 with low bio score; DOWNRANK otherwise
 *
 * Fail-open: any error or missing model returns null (callers treat null as PASS).
 */
class YamNetTfliteGate(
    private val factory: InterpreterFactory,
    private val modelManager: ModelManager,
) : YamNetGate {

    private val mutex = Mutex()
    private var interpreter: InterpreterApi? = null
    private var bioIndices: Set<Int> = emptySet()
    private var noiseIndices: Set<Int> = emptySet()

    override suspend fun classify(pcmFloat32: FloatArray, sampleRateHz: Int): YamNetGateResult? =
        runCatching { classifyInternal(pcmFloat32, sampleRateHz) }.getOrNull()

    @Suppress("ReturnCount")
    private suspend fun classifyInternal(pcmFloat32: FloatArray, sampleRateHz: Int): YamNetGateResult? {
        ensureLoaded() // acquires+releases mutex internally for lazy load
        val resampled = resampleTo16k(pcmFloat32, sampleRateHz)
        return mutex.withLock {
            val interp = interpreter ?: return@withLock null
            var maxBioScore = 0f
            var maxNoiseScore = 0f
            var anyNoiseTopWithLowBio = false
            var frameStart = 0
            while (frameStart < resampled.size) {
                val frame = FloatArray(YAMNET_FRAME_SIZE)
                val end = (frameStart + YAMNET_FRAME_SIZE).coerceAtMost(resampled.size)
                resampled.copyInto(frame, destinationOffset = 0, startIndex = frameStart, endIndex = end)
                val input = arrayOf(frame)
                val output = arrayOf(FloatArray(CLASS_COUNT))
                interp.run(input, output)
                val probs = output[0]
                val bioScore = bioIndices.maxOfOrNull { probs[it] } ?: 0f
                val noiseScore = noiseIndices.maxOfOrNull { probs[it] } ?: 0f
                val topClass = probs.indices.maxByOrNull { probs[it] } ?: 0
                if (bioScore > maxBioScore) maxBioScore = bioScore
                if (noiseScore > maxNoiseScore) maxNoiseScore = noiseScore
                if (topClass in noiseIndices && bioScore < BIO_THRESHOLD) anyNoiseTopWithLowBio = true
                frameStart += YAMNET_FRAME_SIZE
            }
            val passes = !(maxBioScore < BIO_THRESHOLD && anyNoiseTopWithLowBio)
            YamNetGateResult(
                biologicalScore = maxBioScore,
                backgroundScore = maxNoiseScore,
                recommendation = if (passes) GateRecommendation.PASS else GateRecommendation.DOWNRANK,
            )
        }
    }

    private suspend fun ensureLoaded() = mutex.withLock {
        if (interpreter != null) return@withLock
        val state = modelManager.stateFor(YamNetV1.descriptor) as? ModelInstallState.Ready
            ?: return@withLock
        val classMap = state.labelsFile.useLines(block = ::parseClassMap)
        bioIndices = BIOLOGICAL_DISPLAY_NAMES.mapNotNull { classMap[it] }.toSet()
        noiseIndices = NOISE_DISPLAY_NAMES.mapNotNull { classMap[it] }.toSet()
        interpreter = factory.create(state.modelFile, threads = 1)
    }

    private fun resampleTo16k(input: FloatArray, fromRate: Int): FloatArray {
        if (fromRate == YAMNET_SAMPLE_RATE || input.size < 2) return input
        val ratio = fromRate.toDouble() / YAMNET_SAMPLE_RATE
        val outLen = ((input.size - 1) / ratio).toInt() + 1
        return FloatArray(outLen) { i ->
            val pos = i * ratio
            val i0 = pos.toInt()
            val i1 = (i0 + 1).coerceAtMost(input.size - 1)
            val frac = (pos - i0).toFloat()
            input[i0] + (input[i1] - input[i0]) * frac
        }
    }

    override suspend fun close() {
        mutex.withLock {
            runCatching { interpreter?.close() }
            interpreter = null
        }
    }

    companion object {
        private const val YAMNET_SAMPLE_RATE = 16_000
        private const val YAMNET_FRAME_SIZE = 15_600 // 0.975 s at 16 kHz
        private const val CLASS_COUNT = 521
        private const val BIO_THRESHOLD = 0.15f

        // Display names exactly as in yamnet_class_map.csv: an unknown name is silently ignored.
        internal val BIOLOGICAL_DISPLAY_NAMES = setOf(
            "Animal", "Wild animals", "Silence",
            "Bird", "Bird vocalization, bird call, bird song", "Chirp, tweet",
            "Squawk", "Pigeon, dove", "Coo", "Crow", "Caw",
            "Bird flight, flapping wings",
            "Owl", "Hoot",
            "Frog", "Croak",
            "Insect", "Cricket", "Bee, wasp, etc.",
            "Rodents, rats, mice", "Squeak",
            "Canidae, dogs, wolves", "Howl", "Bow-wow",
            "Roar", "Caterwaul",
            "Cattle, bovinae", "Moo", "Whale vocalization",
        )

        // No "Mechanical fan": steady road hum reads as one while birds are still audible over it.
        internal val NOISE_DISPLAY_NAMES = setOf(
            "Speech", "Engine", "Motor vehicle (road)", "Car", "Motorcycle", "Truck",
            "Rail transport", "Boat, Water vehicle", "Aircraft",
            "Wind", "Rain", "Thunder", "Music",
        )

        /** Names with a comma are quoted in the file. */
        internal fun parseClassMap(lines: Sequence<String>): Map<String, Int> =
            lines.drop(1).mapNotNull { line -> // skip header: index,mid,display_name
                val parts = line.split(",", limit = 3)
                val index = parts[0].trim().toIntOrNull()
                if (parts.size == 3 && index != null) parts[2].trim().removeSurrounding("\"") to index else null
            }.toMap()
    }
}
