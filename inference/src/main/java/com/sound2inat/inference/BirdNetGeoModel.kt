package com.sound2inat.inference

import com.sound2inat.modelmanager.BirdNetGeoV3
import com.sound2inat.modelmanager.ModelInstallState
import com.sound2inat.modelmanager.ModelManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * BirdNET Geomodel V3 wrapper. Input `[lat, lon, week]` with week 1–48 as is;
 * output one occurrence probability per geomodel species. Species at or above
 * [THRESHOLD] (BirdNET-Analyzer's default) get multiplier 1, rarer ones 0;
 * species the geomodel does not know are absent. [withPrior] drops both 0 and
 * absent, unless asked to keep unknown species (Perch, see [ProductionPerchAnalysisJob]).
 *
 * Fail-open: any error (model not installed, broken interpreter, label/output
 * size mismatch) returns `null` so the calling pipeline keeps the audio-only
 * confidence rather than silently zeroing every species.
 */
class BirdNetGeoModel(
    private val factory: InterpreterFactory,
    private val modelManager: ModelManager,
) {

    private val mutex = Mutex()
    private var interpreter: InterpreterApi? = null
    private var names: List<String> = emptyList()

    /** Scientific name → 1 (likely here this week) or 0 (known, unlikely) for every geomodel species; null = no filter. */
    suspend fun priorsByScientificName(
        latitude: Double,
        longitude: Double,
        weekOfYear: Int,
    ): Map<String, Float>? = runCatching {
        computePriors(latitude, longitude, weekOfYear)
    }.getOrNull()

    private suspend fun computePriors(latitude: Double, longitude: Double, weekOfYear: Int): Map<String, Float>? =
        mutex.withLock {
            ensureLoadedUnlocked()
            val interp = interpreter ?: return@withLock null
            if (names.isEmpty()) return@withLock null
            val input = arrayOf(floatArrayOf(latitude.toFloat(), longitude.toFloat(), weekOfYear.toFloat()))
            val output = arrayOf(FloatArray(names.size))
            interp.run(input, output)
            names.indices.associate { names[it] to if (output[0][it] >= THRESHOLD) 1f else 0f }
        }

    private suspend fun ensureLoadedUnlocked() {
        if (interpreter != null) return
        val state = modelManager.stateFor(BirdNetGeoV3.descriptor) as? ModelInstallState.Ready ?: return
        names = parseNames(state.labelsFile)
        interpreter = factory.create(state.modelFile, threads = 1, allowDelegate = false)
    }

    /** Labels file is tab-separated `birdnet_id<TAB>scientific name<TAB>common name`, in output order. */
    private fun parseNames(file: File): List<String> =
        file.readLines().filter { it.isNotBlank() }.map { it.split('\t')[1] }

    companion object {
        private const val THRESHOLD = 0.03f

        /** Maps a BirdNET week-of-year (1–48). [dayOfYear] should be 1–366. */
        fun weekOfYearFromDayOfYear(dayOfYear: Int): Int =
            kotlin.math.ceil(dayOfYear * 48.0 / 366.0).toInt().coerceIn(1, 48)
    }
}
