package com.sound2inat.inference

import kotlinx.coroutines.flow.first
import java.util.Calendar

/**
 * BirdNET location/week priors, shared by offline analysis and live recording
 * so both drop the same out-of-range species.
 */
class BirdNetGeoPriors(
    private val meta: BirdNetGeoModel?,
    private val settings: InferenceSettings,
) {
    /**
     * Species → multiplier for this place and week, or null when nothing should
     * be applied: meta-model missing, disabled in Settings, or no coordinates
     * known. Without the recording's own coordinates the last known ones are used.
     */
    suspend fun forRecording(latitude: Double?, longitude: Double?, observedAtMillis: Long): Map<String, Float>? {
        val model = meta ?: return null
        if (!settings.birdNetMetaEnabled.first()) return null
        val lat = latitude ?: settings.lastKnownLat.first() ?: return null
        val lon = longitude ?: settings.lastKnownLon.first() ?: return null
        val cal = Calendar.getInstance()
        cal.timeInMillis = if (observedAtMillis > 0L) observedAtMillis else System.currentTimeMillis()
        val week = BirdNetGeoModel.weekOfYearFromDayOfYear(cal.get(Calendar.DAY_OF_YEAR))
        return model.priorsByScientificName(lat, lon, week)
    }
}

/**
 * Null when [priors] rule the species out; otherwise the confidence scaled by its multiplier.
 * A species missing from [priors] is ruled out, or kept as is with [keepUnknown] — for models whose
 * label space (frogs, insects) reaches beyond the geomodel's.
 */
fun WindowPrediction.withPrior(priors: Map<String, Float>, keepUnknown: Boolean = false): WindowPrediction? {
    val mult = priors[taxonScientificName] ?: if (keepUnknown) return this else 0f
    return when {
        mult <= 0f -> null
        mult >= 1f -> this
        else -> copy(confidence = confidence * mult)
    }
}
