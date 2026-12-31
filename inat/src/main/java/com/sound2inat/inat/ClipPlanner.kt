package com.sound2inat.inat

import com.sound2inat.audio.RumbleProfile
import com.sound2inat.inference.FragmentRange

internal const val CLUSTER_GAP_MS = 30_000L
internal const val CLIP_PADDING_MS = 1_000L

/** Limits for species none of whose windows have stored confidence. */
internal const val MAX_UNSCORED_CLIP_S = 60L
internal const val MAX_UNSCORED_CLIPS = 5

/** Limits for species with stored confidence. */
internal const val MAX_SCORED_CLIPS = 3
internal const val MAX_SCORED_CLIP_MS = 15_000L

/** Step at which confidence is sampled along a candidate clip; window starts and ends fall on it. */
private const val SCORE_STEP_MS = 500L

/**
 * Stands in for a window stored without confidence next to ones that have it:
 * low enough to rank last, above zero so that a longer call still beats a shorter one.
 */
private const val UNKNOWN_CONFIDENCE = 0.05f

/**
 * Confidence taken off per decibel of rumble above the tolerated level. Tuned on
 * field recordings: a larger penalty starts to trade away places where the
 * species is heard better.
 */
private const val RUMBLE_PENALTY_PER_DB = 0.04f
private const val TOLERATED_RUMBLE_DB = 6f

/**
 * Maximum spectrogram window length (seconds). `SpectrogramPngRenderer`
 * emits ~94 columns/second, so a 10 s window yields a ~940 px wide PNG —
 * compact enough that iNat's `large` thumbnail (max 1024 px) keeps full
 * resolution without horizontal squashing.
 */
internal const val MAX_SPECTROGRAM_S = 10L

/** A single sound clip range to upload, in millisecond offsets into the source WAV. */
data class ClipRange(val startMs: Long, val endMs: Long) {
    init {
        require(endMs > startMs) { "ClipRange must have positive duration ($startMs..$endMs)" }
    }

    val durationMs: Long get() = endMs - startMs
}

/**
 * Plans the upload clips for a single species' detections.
 *
 * When windows have stored confidence, up to [MAX_SCORED_CLIPS] clips of at
 * most [MAX_SCORED_CLIP_MS] are built, each around the surest window not yet
 * covered, so the surest clip comes first. Rumble of cars and wind lowers
 * confidence, which moves clips off it when the species is heard nearly as well
 * elsewhere.
 *
 * Algorithm when no window has it:
 *   1. Sort detection [FragmentRange]s by `startMs`.
 *   2. Group into clusters: a new cluster starts whenever the gap between
 *      consecutive ranges is `>= CLUSTER_GAP_MS` (strictly less -> same cluster).
 *   3. For each cluster, compute `[clusterStart - CLIP_PADDING_MS,
 *      clusterEnd + CLIP_PADDING_MS]`, clamped to `[0, recordingDurationMs]`.
 *      If the result is longer than [MAX_UNSCORED_CLIP_S] seconds, trim to exactly
 *      `MAX_UNSCORED_CLIP_S * 1000` ms centred on the cluster's midpoint.
 *   4. If more than [MAX_UNSCORED_CLIPS] clusters survive, keep the
 *      top-N by **range count** (cluster density) - clusters with more
 *      detections are more likely to contain a clear call. Ties broken by
 *      earlier startMs so the choice is deterministic and reproducible.
 *
 * Legacy detections (empty fragment ranges) fall back to a single clip.
 */
object ClipPlanner {

    fun plan(
        fragmentRanges: List<FragmentRange>,
        firstSeenMs: Long,
        lastSeenMs: Long,
        recordingDurationMs: Long,
        rumble: RumbleProfile,
    ): List<ClipRange> {
        if (fragmentRanges.any { it.confidence != null }) {
            return planByConfidence(fragmentRanges, recordingDurationMs, rumble)
        }

        val maxClipMs = MAX_UNSCORED_CLIP_S * 1000L
        if (fragmentRanges.isEmpty()) {
            val raw = padded(firstSeenMs, lastSeenMs, recordingDurationMs)
            return listOf(trimAroundMidpoint(raw, midMs = (firstSeenMs + lastSeenMs) / 2L, maxClipMs))
        }
        val sorted = fragmentRanges.sortedBy { it.startMs }
        val clusters = mutableListOf<MutableList<FragmentRange>>()
        for (r in sorted) {
            val cur = clusters.lastOrNull()
            // Gap < CLUSTER_GAP_MS -> same cluster. >= -> split.
            if (cur != null && r.startMs - cur.last().endMs < CLUSTER_GAP_MS) {
                cur += r
            } else {
                clusters += mutableListOf(r)
            }
        }
        data class Scored(val clip: ClipRange, val density: Int, val startMs: Long)
        val scored = clusters.map { cluster ->
            val clusterStart = cluster.first().startMs
            val clusterEnd = cluster.last().endMs
            val raw = padded(clusterStart, clusterEnd, recordingDurationMs)
            val midMs = (clusterStart + clusterEnd) / 2L
            Scored(
                clip = trimAroundMidpoint(raw, midMs, maxClipMs),
                density = cluster.size,
                startMs = clusterStart,
            )
        }
        val kept = if (scored.size <= MAX_UNSCORED_CLIPS) {
            scored
        } else {
            scored
                .sortedWith(compareByDescending<Scored> { it.density }.thenBy { it.startMs })
                .take(MAX_UNSCORED_CLIPS)
        }
        return kept.map { it.clip }.sortedBy { it.startMs }
    }

    private fun planByConfidence(
        ranges: List<FragmentRange>,
        recordingDurationMs: Long,
        rumble: RumbleProfile,
    ): List<ClipRange> {
        val clips = mutableListOf<ClipRange>()
        // The stored duration can be shorter than the audio (wall-clock drift during recording).
        var free = ranges.filter { it.startMs < recordingDurationMs }.sortedBy { it.startMs }
        while (free.isNotEmpty() && clips.size < MAX_SCORED_CLIPS) {
            val best = surestSpan(free, MAX_SCORED_CLIP_MS - 2 * CLIP_PADDING_MS, rumble)
            val clip = padded(best.startMs, best.endMs, recordingDurationMs)
            clips += clip
            free = free.filter {
                it.endMs + CLIP_PADDING_MS <= clip.startMs || it.startMs - CLIP_PADDING_MS >= clip.endMs
            }
        }
        return clips
    }

    /**
     * The span of whole windows, at most [maxMs] long, around the surest window
     * of [sorted]. Among such spans the one with the highest confidence summed
     * over time wins. Overlapping windows count once, by the surest one, so a
     * model with a shorter hop does not outweigh the other. Moments with
     * [rumble] lose confidence throughout. [sorted] is non-empty and ordered by
     * start.
     */
    private fun surestSpan(sorted: List<FragmentRange>, maxMs: Long, rumble: RumbleProfile): ClipRange {
        val surest = sorted.maxBy { it.sureness - rumble.meanPenalty(it) }
        val spans = sorted
            .filter { it.startMs <= surest.startMs && surest.endMs <= it.startMs + maxMs }
            .flatMap { first ->
                val inReach = sorted.filter { it.startMs >= first.startMs && it.endMs <= first.startMs + maxMs }
                inReach.map { it.endMs }.filter { it >= surest.endMs }.distinct()
                    .map { end -> inReach.filter { it.endMs <= end } }
            }
            .ifEmpty { listOf(listOf(surest)) }
        val best = spans.maxBy { summedSureness(it, rumble) }
        return ClipRange(best.first().startMs, best.maxOf { it.endMs })
    }

    private fun summedSureness(span: List<FragmentRange>, rumble: RumbleProfile): Double =
        (span.first().startMs until span.maxOf { it.endMs } step SCORE_STEP_MS).sumOf { t ->
            val sureness = span.maxOf { if (t in it.startMs until it.endMs) it.sureness else 0f }
            (sureness - rumble.penaltyAt(t)).toDouble()
        }

    private fun RumbleProfile.meanPenalty(range: FragmentRange): Double =
        (range.startMs until range.endMs step SCORE_STEP_MS).map { penaltyAt(it) }.average()

    private fun RumbleProfile.penaltyAt(ms: Long): Float =
        (excessDbAt(ms) - TOLERATED_RUMBLE_DB).coerceAtLeast(0f) * RUMBLE_PENALTY_PER_DB

    private val FragmentRange.sureness: Float get() = confidence ?: UNKNOWN_CONFIDENCE

    private fun padded(startMs: Long, endMs: Long, recordingDurationMs: Long) = ClipRange(
        startMs = (startMs - CLIP_PADDING_MS).coerceAtLeast(0L),
        endMs = (endMs + CLIP_PADDING_MS).coerceAtMost(recordingDurationMs),
    )

    /**
     * Picks the sub-window of [clipRange] to render the spectrogram PNG from:
     * around the surest of [fragmentRanges] (in absolute WAV milliseconds), or
     * where they are densest when none has stored confidence. Returns at most
     * [MAX_SPECTROGRAM_S] seconds of audio centred on the best region of the
     * clip; if [clipRange] is already shorter than the cap, returns it unchanged.
     *
     * When no entry of [fragmentRanges] intersects [clipRange] (e.g. legacy
     * detections), falls back to the clip's midpoint as the centre.
     *
     * **Tiebreak on density:** when multiple candidate windows hit the same
     * range count, the centre is taken from the **median-by-position** tied
     * candidate, so the window straddles the cluster's geometric centre
     * rather than hugging one edge. This guarantees that a cluster wider than
     * `maxMs / 2` (i.e. detections spread across more than 5 s in a 10 s
     * spectrogram window) still gets a window covering the whole cluster
     * where possible, not one that clips the tail off.
     */
    fun peakSpectrogramWindow(
        clipRange: ClipRange,
        fragmentRanges: List<FragmentRange>,
        rumble: RumbleProfile,
    ): ClipRange {
        val maxMs = MAX_SPECTROGRAM_S * 1000L
        if (clipRange.durationMs <= maxMs) return clipRange
        val inClip = fragmentRanges.filter {
            it.endMs > clipRange.startMs && it.startMs < clipRange.endMs
        }
        val centre: Long = if (inClip.isEmpty()) {
            (clipRange.startMs + clipRange.endMs) / 2L
        } else if (inClip.any { it.confidence != null }) {
            surestSpan(inClip.sortedBy { it.startMs }, maxMs, rumble).let { (it.startMs + it.endMs) / 2L }
        } else {
            // Score each candidate by the count of inClip ranges intersecting
            // the window centred on its midpoint, clamped to clipRange.
            data class Scored(val centreMs: Long, val density: Int, val orderIdx: Int)
            val candidates = inClip.mapIndexed { idx, r ->
                val cMid = (r.startMs + r.endMs) / 2L
                val winStart = (cMid - maxMs / 2L).coerceAtLeast(clipRange.startMs)
                val winEnd = (winStart + maxMs).coerceAtMost(clipRange.endMs)
                val actualStart = (winEnd - maxMs).coerceAtLeast(clipRange.startMs)
                val density = inClip.count { it.endMs > actualStart && it.startMs < winEnd }
                Scored(centreMs = (actualStart + winEnd) / 2L, density = density, orderIdx = idx)
            }
            val maxDensity = candidates.maxOf { it.density }
            val tied = candidates.filter { it.density == maxDensity }.sortedBy { it.centreMs }
            // Median by position among ties — straddles the cluster's centre.
            tied[tied.size / 2].centreMs
        }
        val half = maxMs / 2L
        val rawStart = (centre - half).coerceAtLeast(clipRange.startMs)
        val rawEnd = (rawStart + maxMs).coerceAtMost(clipRange.endMs)
        val finalStart = (rawEnd - maxMs).coerceAtLeast(clipRange.startMs)
        return ClipRange(startMs = finalStart, endMs = rawEnd)
    }

    // invariant: midMs in raw.startMs..raw.endMs
    private fun trimAroundMidpoint(raw: ClipRange, midMs: Long, maxClipMs: Long): ClipRange {
        if (raw.durationMs <= maxClipMs) return raw
        val half = maxClipMs / 2L
        val centred = ClipRange(
            startMs = (midMs - half).coerceAtLeast(raw.startMs),
            endMs = (midMs + half).coerceAtMost(raw.endMs),
        )
        val needLeft = maxClipMs - centred.durationMs
        return when {
            needLeft <= 0 -> centred
            centred.endMs == raw.endMs ->
                ClipRange(startMs = (centred.startMs - needLeft).coerceAtLeast(raw.startMs), endMs = centred.endMs)
            centred.startMs == raw.startMs ->
                ClipRange(startMs = centred.startMs, endMs = (centred.endMs + needLeft).coerceAtMost(raw.endMs))
            // Unreachable on valid input: when both ends sit strictly inside
            // `raw`, `centred` is already `maxClipMs` wide and `needLeft <= 0`
            // handles it above. The only way to reach this branch is `midMs`
            // outside `[raw.startMs, raw.endMs]` — which violates the
            // invariant documented above. The only caller ([ClipPlanner.plan])
            // builds `midMs` from a cluster's own range, so it cannot happen.
            else -> error(
                "trimAroundMidpoint: unreachable else branch " +
                    "(raw=$raw, mid=$midMs, max=$maxClipMs, centred=$centred)",
            )
        }
    }
}
