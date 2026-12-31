package com.sound2inat.inference

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DetectionAggregatorTest {
    private val agg = DetectionAggregator(minConfidence = 0.10f)

    @Test
    fun `aggregates per species with max confidence and time bounds`() {
        val preds = listOf(
            wp(0, 3_000, "Parus major", 0.8f),
            wp(1_000, 4_000, "Parus major", 0.6f),
            wp(2_000, 5_000, "Sylvia atricapilla", 0.3f),
            wp(3_000, 6_000, "Parus major", 0.9f),
        )
        val out = agg.aggregate(preds).associateBy { it.taxonScientificName }
        val a = out.getValue("Parus major")
        assertThat(a.maxConfidence).isEqualTo(0.9f)
        assertThat(a.detectedWindows).isEqualTo(3)
        assertThat(a.firstSeenMs).isEqualTo(0L)
        assertThat(a.lastSeenMs).isEqualTo(6_000L)
        assertThat(out["Sylvia atricapilla"]!!.detectedWindows).isEqualTo(1)
    }

    @Test
    fun `drops predictions below min confidence`() {
        val preds = listOf(
            wp(0, 3_000, "Parus major", 0.05f),
            wp(0, 3_000, "Sylvia atricapilla", 0.20f),
        )
        val out = agg.aggregate(preds).map { it.taxonScientificName }
        assertThat(out).containsExactly("Sylvia atricapilla")
    }

    @Test
    fun `sorted by max confidence desc`() {
        val preds = listOf(
            wp(0, 3_000, "Genus low", 0.3f),
            wp(0, 3_000, "Genus high", 0.9f),
            wp(0, 3_000, "Genus mid", 0.6f),
        )
        val out = agg.aggregate(preds).map { it.taxonScientificName }
        assertThat(out).containsExactly("Genus high", "Genus mid", "Genus low").inOrder()
    }

    @Test
    fun `drops BirdNET noise labels (single-token names like Fireworks Engine)`() {
        // BirdNET v2.4 labels.txt mixes real binomials ("Parus major") with
        // single-word noise classes ("Fireworks", "Engine", "Siren"). The
        // single-word ones must never reach the user's draft, otherwise
        // iNat happily resolves "Fireworks" to a plant (Solidago rugosa).
        val preds = listOf(
            wp(0, 3_000, "Parus major", 0.8f),
            wp(0, 3_000, "Fireworks", 0.7f),
            wp(0, 3_000, "Engine", 0.6f),
            wp(0, 3_000, "Sylvia atricapilla", 0.5f),
            wp(0, 3_000, "Siren", 0.4f),
        )
        val out = agg.aggregate(preds).map { it.taxonScientificName }
        assertThat(out).containsExactly("Parus major", "Sylvia atricapilla").inOrder()
    }

    @Test
    fun `minWindows filters species seen fewer times than threshold`() {
        val agg2 = DetectionAggregator(minConfidence = 0.10f, minWindows = 2)
        val preds = listOf(
            wp(0, 3_000, "Parus major", 0.8f),
            wp(1_000, 4_000, "Parus major", 0.6f), // 2 windows — passes
            wp(0, 3_000, "Sylvia atricapilla", 0.9f), // 1 window — filtered
        )
        val out = agg2.aggregate(preds).map { it.taxonScientificName }
        assertThat(out).containsExactly("Parus major")
    }

    @Test
    fun `minWindows defaults to 1 — single-window species pass`() {
        val agg1 = DetectionAggregator(minConfidence = 0.10f) // default minWindows = 1
        val preds = listOf(wp(0, 3_000, "Parus major", 0.8f))
        val out = agg1.aggregate(preds).map { it.taxonScientificName }
        assertThat(out).containsExactly("Parus major")
    }

    @Test
    fun `incremental addWindow yields same result as batch aggregate`() {
        val preds = listOf(
            WindowPrediction(0L, 3000L, "Turdus merula", "Blackbird", 0.8f, "birdnet_v2_4"),
            WindowPrediction(1500L, 4500L, "Turdus merula", "Blackbird", 0.6f, "birdnet_v2_4"),
            WindowPrediction(0L, 3000L, "Erithacus rubecula", "Robin", 0.7f, "birdnet_v2_4"),
        )
        val batch = DetectionAggregator(minConfidence = 0.5f).aggregate(preds)
        val incremental = DetectionAggregator(minConfidence = 0.5f)
        var snapshot: List<AggregatedDetection> = emptyList()
        for (p in preds) snapshot = incremental.addWindow(p)
        assertThat(snapshot).containsExactlyElementsIn(batch).inOrder()
    }

    @Test
    fun `addWindow filters below threshold and noise labels`() {
        val agg = DetectionAggregator(minConfidence = 0.5f)
        agg.addWindow(WindowPrediction(0L, 3000L, "Fireworks", null, 0.9f, "birdnet_v2_4"))
        agg.addWindow(WindowPrediction(0L, 3000L, "Turdus merula", null, 0.3f, "birdnet_v2_4"))
        val snap = agg.addWindow(WindowPrediction(1500L, 4500L, "Turdus merula", null, 0.7f, "birdnet_v2_4"))
        assertThat(snap).hasSize(1)
        assertThat(snap[0].taxonScientificName).isEqualTo("Turdus merula")
        assertThat(snap[0].detectedWindows).isEqualTo(1)
    }

    @Test
    fun `reset clears incremental state`() {
        val agg = DetectionAggregator(minConfidence = 0.0f)
        agg.addWindow(WindowPrediction(0L, 3000L, "Turdus merula", null, 0.9f, "x"))
        agg.reset()
        val snap = agg.snapshot()
        assertThat(snap).isEmpty()
    }

    @Test
    fun `snapshot returns last aggregated state without adding`() {
        val agg = DetectionAggregator(minConfidence = 0.0f)
        agg.addWindow(WindowPrediction(0L, 3000L, "Parus major", null, 0.8f, "x"))
        val a = agg.snapshot()
        val b = agg.snapshot()
        assertThat(a).isEqualTo(b)
    }

    @Test
    fun `fragment ranges accumulated per window`() {
        val preds = listOf(
            wp(0, 3_000, "Parus major", 0.8f),
            wp(1_000, 4_000, "Parus major", 0.6f),
            wp(2_000, 5_000, "Parus major", 0.9f),
        )
        val out = agg.aggregate(preds).first()
        assertThat(out.fragmentRanges).containsExactly(
            FragmentRange(0L, 3_000L, 0.8f),
            FragmentRange(1_000L, 4_000L, 0.6f),
            FragmentRange(2_000L, 5_000L, 0.9f),
        ).inOrder()
    }

    @Test
    fun `live path keeps the confidence of each window`() {
        agg.addWindow(wp(1_000, 4_000, "Parus major", 0.6f))
        val out = agg.addWindow(wp(0, 3_000, "Parus major", 0.8f)).first()

        assertThat(out.fragmentRanges)
            .containsExactly(FragmentRange(0L, 3_000L, 0.8f), FragmentRange(1_000L, 4_000L, 0.6f)).inOrder()
    }

    @Test
    fun `aggregated confidence is average of all window confidences`() {
        val preds = listOf(
            wp(0, 3_000, "Parus major", 0.8f),
            wp(1_000, 4_000, "Parus major", 0.6f),
            wp(2_000, 5_000, "Parus major", 0.7f),
        )
        val out = agg.aggregate(preds).first()
        // (0.8 + 0.6 + 0.7) / 3 = 0.7
        assertThat(out.aggregatedConfidence).isWithin(1e-6f).of(0.7f)
    }

    @Test
    fun `fragment ranges sorted by startMs`() {
        // Feed windows out of chronological order
        val preds = listOf(
            wp(2_000, 5_000, "Parus major", 0.7f),
            wp(0, 3_000, "Parus major", 0.8f),
            wp(1_000, 4_000, "Parus major", 0.6f),
        )
        val out = agg.aggregate(preds).first()
        val starts = out.fragmentRanges.map { it.startMs }
        assertThat(starts).containsExactly(0L, 1_000L, 2_000L).inOrder()
    }

    @Test
    fun `per-source maps populated from source-tagged predictions`() {
        val preds = listOf(
            WindowPrediction(0L, 3_000L, "Parus major", null, 0.85f, "birdnet_v2_4"),
            WindowPrediction(3_000L, 6_000L, "Parus major", null, 0.70f, "birdnet_v2_4"),
            WindowPrediction(1_000L, 6_000L, "Parus major", null, 0.62f, "perch_v2"),
        )
        val out = DetectionAggregator(minConfidence = 0.10f).aggregate(preds).first()

        assertThat(out.windowsBySource).containsExactly("birdnet_v2_4", 2, "perch_v2", 1)
        assertThat(out.firstSeenBySource).containsExactly("birdnet_v2_4", 0L, "perch_v2", 1_000L)
        assertThat(out.lastSeenBySource).containsExactly("birdnet_v2_4", 6_000L, "perch_v2", 6_000L)
    }

    @Test
    fun `per-source maps empty when all predictions have no source tag`() {
        val preds = listOf(
            wp(0L, 3_000L, "Parus major", 0.8f), // source = "" (default wp helper)
            wp(1_000L, 4_000L, "Parus major", 0.6f),
        )
        val out = DetectionAggregator(minConfidence = 0.10f).aggregate(preds).first()

        assertThat(out.windowsBySource).isEmpty()
        assertThat(out.firstSeenBySource).isEmpty()
        assertThat(out.lastSeenBySource).isEmpty()
    }

    @Test
    fun `streaming hides a species until it has minWindows windows`() {
        val a = DetectionAggregator(minConfidence = 0.5f, minWindows = 2)
        assertThat(a.addWindow(wp(0, 3_000, "Parus major", 0.8f))).isEmpty()
        assertThat(a.addWindow(wp(1_500, 4_500, "Parus major", 0.3f))).isEmpty() // below threshold
        assertThat(a.addWindow(wp(3_000, 6_000, "Parus major", 0.6f)).single().detectedWindows).isEqualTo(2)
    }

    @Test
    fun `incremental equals batch for shuffled windows`() {
        val preds = listOf(
            wp(3_000, 6_000, "Parus major", 0.6f),
            wp(0, 3_000, "Parus major", 0.3f),
            wp(1_500, 4_500, "Sylvia atricapilla", 0.9f),
            wp(1_500, 4_500, "Parus major", 0.8f),
            wp(4_500, 7_500, "Sylvia atricapilla", 0.25f),
        )
        val batch = DetectionAggregator(0.5f, 2).aggregate(preds)
        val inc = DetectionAggregator(0.5f, 2)
        var snap = emptyList<AggregatedDetection>()
        for (p in preds) snap = inc.addWindow(p)
        assertThat(snap).containsExactlyElementsIn(batch).inOrder()
        assertThat(snap.map { it.taxonScientificName }).containsExactly("Parus major")
    }

    @Test
    fun `addWindow returns the same snapshot instance when nothing visible changed`() {
        val a = DetectionAggregator(minConfidence = 0.5f, minWindows = 2)
        a.addWindow(wp(0, 3_000, "Parus major", 0.8f))
        val shown = a.addWindow(wp(1_500, 4_500, "Parus major", 0.7f))
        assertThat(shown).hasSize(1)
        // below threshold, noise label, and a window of an unconfirmed species
        assertThat(a.addWindow(wp(3_000, 6_000, "Parus major", 0.05f))).isSameInstanceAs(shown)
        assertThat(a.addWindow(wp(3_000, 6_000, "Fireworks", 0.9f))).isSameInstanceAs(shown)
        assertThat(a.addWindow(wp(3_000, 6_000, "Sylvia atricapilla", 0.9f))).isSameInstanceAs(shown)
        // a window of a confirmed species rebuilds
        assertThat(a.addWindow(wp(3_000, 6_000, "Parus major", 0.6f)).single().detectedWindows).isEqualTo(3)
    }

    private fun wp(s: Long, e: Long, t: String, c: Float) =
        WindowPrediction(s, e, t, t, c)
}
