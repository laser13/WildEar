package com.sound2inat.inference

/**
 * Aggregates per-window predictions into per-species detections. Windows below
 * [minConfidence] are dropped; a species is reported once it has [minWindows]
 * windows. The streaming path ([addWindow] / [snapshot]) and the batch path
 * ([aggregate]) agree regardless of window order.
 */
class DetectionAggregator(
    private val minConfidence: Float = 0.10f,
    private val minWindows: Int = 1,
) {
    private val lock = Any()

    // Last built snapshot; null when a reported species changed since.
    private var cachedSnapshot: List<AggregatedDetection>? = null

    // Per-taxon running accumulators for the streaming path (addWindow / snapshot).
    private val accumulators = LinkedHashMap<String, Accumulator>()

    /**
     * Streaming update: appends [pred] to its per-taxon accumulator and returns
     * the current sorted snapshot.
     *
     * The snapshot is rebuilt only when the window belongs to a reported
     * species. A rejected window, or one for a species that is not confirmed
     * yet, returns the **same list instance** as the previous call, so callers
     * can skip their own work with a reference check. BirdNET emits dozens of
     * low-confidence predictions per window; this keeps them cheap.
     */
    fun addWindow(pred: WindowPrediction): List<AggregatedDetection> = synchronized(lock) {
        if (pred.confidence >= minConfidence && isLivingTaxon(pred.taxonScientificName)) {
            val acc = accumulators.getOrPut(pred.taxonScientificName) { Accumulator(pred.taxonScientificName) }
            acc.add(pred)
            if (acc.windowCount >= minWindows) cachedSnapshot = null
        }
        currentSnapshot()
    }

    /** Returns the current aggregated state without adding a new window. */
    fun snapshot(): List<AggregatedDetection> = synchronized(lock) { currentSnapshot() }

    /** Drops accumulated windows (e.g. between recordings). */
    fun reset() = synchronized(lock) {
        accumulators.clear()
        cachedSnapshot = null
    }

    private fun currentSnapshot(): List<AggregatedDetection> =
        cachedSnapshot ?: accumulators.values
            .filter { it.windowCount >= minWindows }
            .map { it.toDetection() }
            .sortedByDescending { it.maxConfidence }
            .also { cachedSnapshot = it }

    /**
     * Stateless batch aggregation with the same rule as the streaming path.
     * Used by the offline inference path ([InferenceRunner]).
     */
    fun aggregate(preds: List<WindowPrediction>): List<AggregatedDetection> =
        preds
            .filter { it.confidence >= minConfidence }
            .filter { isLivingTaxon(it.taxonScientificName) }
            .groupBy { it.taxonScientificName }
            .filter { (_, items) -> items.size >= minWindows }
            .map { (taxon, items) ->
                val groupedBySource = items.filter { it.source.isNotEmpty() }.groupBy { it.source }
                val bySource = groupedBySource.mapValues { (_, src) -> src.maxOf { it.confidence } }
                val windowsBySource = groupedBySource.mapValues { (_, src) -> src.size }
                val firstSeenBySource = groupedBySource.mapValues { (_, src) -> src.minOf { it.startMs } }
                val lastSeenBySource = groupedBySource.mapValues { (_, src) -> src.maxOf { it.endMs } }
                val ranges = items
                    .map { FragmentRange(it.startMs, it.endMs, it.confidence) }
                    .sortedBy { it.startMs }
                AggregatedDetection(
                    taxonScientificName = taxon,
                    taxonCommonName = items.firstNotNullOfOrNull { it.taxonCommonName },
                    maxConfidence = items.maxOf { it.confidence },
                    detectedWindows = items.size,
                    firstSeenMs = items.minOf { it.startMs },
                    lastSeenMs = items.maxOf { it.endMs },
                    confidenceBySource = bySource,
                    windowsBySource = windowsBySource,
                    firstSeenBySource = firstSeenBySource,
                    lastSeenBySource = lastSeenBySource,
                    fragmentRanges = ranges,
                    aggregatedConfidence = items.map { it.confidence }.average().toFloat(),
                )
            }
            .sortedByDescending { it.maxConfidence }

    /**
     * BirdNET v2.4 ships `noise` classes alongside species — labels like
     * `Fireworks_Fireworks`, `Engine_Engine`, `Siren_Siren`, `Power tools_…`.
     * They're useful inside the model (they mop up non-bird audio so a real
     * species doesn't get the prediction), but downstream they masquerade
     * as detections, end up in the Review list, and (worst) iNaturalist
     * happily resolves "Fireworks" to a *plant* — `Solidago rugosa` —
     * because `/taxa?q=...` is full-text across all kingdoms.
     *
     * Filter rule: a real Linnaean binomial is always "Genus species" —
     * two words separated by whitespace. Noise labels are single tokens.
     * This is a sharp, false-positive-safe heuristic.
     */
    private fun isLivingTaxon(scientificName: String): Boolean =
        scientificName.trim().contains(' ')

    /**
     * Per-taxon running state for the incremental streaming path.
     * Mirrors the computation in [aggregate] exactly so that [currentSnapshot]
     * and [aggregate] produce identical [AggregatedDetection] values.
     *
     * [confSum] uses Double to match [List.average]'s internal accumulation,
     * ensuring [AggregatedDetection.aggregatedConfidence] is bit-for-bit equal
     * between the incremental and batch paths.
     */
    private class Accumulator(val scientificName: String) {
        var commonName: String? = null
        var maxConf: Float = 0f
        var windowCount: Int = 0
        var firstSeen: Long = Long.MAX_VALUE
        var lastSeen: Long = Long.MIN_VALUE
        val confBySource = mutableMapOf<String, Float>()
        val winsBySource = mutableMapOf<String, Int>()
        val firstBySource = mutableMapOf<String, Long>()
        val lastBySource = mutableMapOf<String, Long>()
        val ranges = mutableListOf<FragmentRange>()
        var confSum: Double = 0.0

        fun add(pred: WindowPrediction) {
            if (commonName == null && pred.taxonCommonName != null) commonName = pred.taxonCommonName
            maxConf = maxOf(maxConf, pred.confidence)
            windowCount++
            firstSeen = minOf(firstSeen, pred.startMs)
            lastSeen = maxOf(lastSeen, pred.endMs)
            confSum += pred.confidence
            val src = pred.source
            if (src.isNotEmpty()) {
                confBySource[src] = maxOf(confBySource.getOrDefault(src, 0f), pred.confidence)
                winsBySource[src] = (winsBySource.getOrDefault(src, 0)) + 1
                firstBySource[src] = minOf(firstBySource.getOrDefault(src, Long.MAX_VALUE), pred.startMs)
                lastBySource[src] = maxOf(lastBySource.getOrDefault(src, 0L), pred.endMs)
            }
            // Maintain ranges sorted by startMs via insertion sort.
            // Windows typically arrive in order, so the while loop executes 0 iterations
            // on average and only scans backwards on out-of-order arrivals.
            val range = FragmentRange(pred.startMs, pred.endMs, pred.confidence)
            var i = ranges.size
            while (i > 0 && ranges[i - 1].startMs > range.startMs) i--
            ranges.add(i, range)
        }

        fun toDetection() = AggregatedDetection(
            taxonScientificName = scientificName,
            taxonCommonName = commonName,
            maxConfidence = maxConf,
            detectedWindows = windowCount,
            firstSeenMs = firstSeen,
            lastSeenMs = lastSeen,
            confidenceBySource = confBySource.toMap(),
            windowsBySource = winsBySource.toMap(),
            firstSeenBySource = firstBySource.toMap(),
            lastSeenBySource = lastBySource.toMap(),
            fragmentRanges = ranges.toList(),
            aggregatedConfidence = (confSum / windowCount).toFloat(),
        )
    }
}
