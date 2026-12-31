package com.sound2inat.inat

import com.sound2inat.audio.RumbleProfile
import com.sound2inat.inference.FragmentRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipPlannerTest {

    private val durationMs = 600_000L // 10 min file

    @Test
    fun `legacy detection without fragment ranges yields one clip from firstSeen,lastSeen window`() {
        val plan = ClipPlanner.plan(
            fragmentRanges = emptyList(),
            firstSeenMs = 10_000L,
            lastSeenMs = 15_000L,
            recordingDurationMs = durationMs,
            rumble = RumbleProfile.NONE,
        )
        assertEquals(1, plan.size)
        assertEquals(9_000L, plan[0].startMs) // 10 s − 1 s padding
        assertEquals(16_000L, plan[0].endMs) // 15 s + 1 s padding
    }

    @Test
    fun `two clusters separated by 45s gap produce two clips`() {
        val ranges = listOf(
            FragmentRange(10_000L, 13_000L),
            FragmentRange(13_000L, 16_000L),
            FragmentRange(61_000L, 64_000L),
            FragmentRange(64_000L, 67_000L),
        )
        val plan = ClipPlanner.plan(
            fragmentRanges = ranges,
            firstSeenMs = 10_000L,
            lastSeenMs = 67_000L,
            recordingDurationMs = durationMs,
            rumble = RumbleProfile.NONE,
        )
        assertEquals(2, plan.size)
        assertEquals(9_000L, plan[0].startMs)
        assertEquals(17_000L, plan[0].endMs)
        assertEquals(60_000L, plan[1].startMs)
        assertEquals(68_000L, plan[1].endMs)
    }

    @Test
    fun `exactly CLUSTER_GAP_MS gap splits clusters (boundary check)`() {
        val ranges = listOf(
            FragmentRange(10_000L, 13_000L),
            FragmentRange(43_000L, 46_000L),
        )
        val plan = ClipPlanner.plan(
            fragmentRanges = ranges,
            firstSeenMs = 10_000L,
            lastSeenMs = 46_000L,
            recordingDurationMs = durationMs,
            rumble = RumbleProfile.NONE,
        )
        assertEquals(2, plan.size)
    }

    @Test
    fun `cluster wider than MAX_UNSCORED_CLIP_S is shrunk to 60s around midpoint`() {
        val ranges = (0L..29L).map { i ->
            FragmentRange(i * 3_000L, i * 3_000L + 3_000L)
        }
        val plan = ClipPlanner.plan(
            fragmentRanges = ranges,
            firstSeenMs = 0L,
            lastSeenMs = 90_000L,
            recordingDurationMs = durationMs,
            rumble = RumbleProfile.NONE,
        )
        assertEquals(1, plan.size)
        val clip = plan[0]
        assertEquals(60_000L, clip.endMs - clip.startMs)
        assertTrue(
            "cluster midpoint (45 s) lies inside the clip",
            clip.startMs <= 45_000L && 45_000L <= clip.endMs,
        )
    }

    @Test
    fun `more than MAX_UNSCORED_CLIPS clusters keeps top-5 by density`() {
        val sparse = (0L until 3L).map { i ->
            FragmentRange(i * 60_000L, i * 60_000L + 3_000L)
        }
        val dense = (3L until 8L).flatMap { i ->
            val base = i * 60_000L
            listOf(
                FragmentRange(base, base + 3_000L),
                FragmentRange(base + 3_000L, base + 6_000L),
                FragmentRange(base + 6_000L, base + 9_000L),
            )
        }
        val ranges = sparse + dense
        val plan = ClipPlanner.plan(
            fragmentRanges = ranges,
            firstSeenMs = 0L,
            lastSeenMs = 429_000L,
            recordingDurationMs = durationMs,
            rumble = RumbleProfile.NONE,
        )
        assertEquals(5, plan.size)
        val starts = plan.map { it.startMs }.sorted()
        assertEquals(listOf(179_000L, 239_000L, 299_000L, 359_000L, 419_000L), starts)
    }

    // Ranges with stored confidence

    private fun planByConfidence(
        vararg ranges: FragmentRange,
        recordingMs: Long = durationMs,
        rumble: RumbleProfile = RumbleProfile.NONE,
    ) = ClipPlanner.plan(
        fragmentRanges = ranges.toList(),
        firstSeenMs = ranges.minOf { it.startMs },
        lastSeenMs = ranges.maxOf { it.endMs },
        recordingDurationMs = recordingMs,
        rumble = rumble,
    )

    @Test
    fun `most confident place comes first even when it has fewer windows`() {
        val plan = planByConfidence(
            FragmentRange(10_000L, 13_000L, 0.3f),
            FragmentRange(11_000L, 14_000L, 0.3f),
            FragmentRange(12_000L, 15_000L, 0.3f),
            FragmentRange(40_000L, 43_000L, 0.9f),
            FragmentRange(43_000L, 46_000L, 0.9f),
        )

        assertEquals(listOf(ClipRange(39_000L, 47_000L), ClipRange(9_000L, 16_000L)), plan)
    }

    @Test
    fun `long singing gives three separate clips of at most 15s`() {
        val plan = planByConfidence(
            *(0L until 60L).map { FragmentRange(it * 1_000L, it * 1_000L + 3_000L, 0.8f) }.toTypedArray(),
        )

        assertEquals(3, plan.size)
        assertTrue(plan.all { it.durationMs <= 15_000L })
        plan.sortedBy { it.startMs }.zipWithNext { a, b -> assertTrue("$a overlaps $b", a.endMs <= b.startMs) }
    }

    @Test
    fun `windows of a second model over the same call do not outweigh a surer call`() {
        val plan = planByConfidence(
            FragmentRange(10_000L, 13_000L, 0.5f),
            FragmentRange(10_000L, 13_000L, 0.5f),
            FragmentRange(40_000L, 43_000L, 0.7f),
        )

        assertEquals(ClipRange(39_000L, 44_000L), plan.first())
    }

    @Test
    fun `clip stays inside the recording`() {
        val plan = planByConfidence(FragmentRange(0L, 3_000L, 0.8f), recordingMs = 3_500L)

        assertEquals(listOf(ClipRange(0L, 3_500L)), plan)
    }

    @Test
    fun `window past the stored duration does not cost the other clips`() {
        val plan = planByConfidence(
            FragmentRange(1_000L, 4_000L, 0.4f),
            FragmentRange(20_000L, 23_000L, 0.9f),
            recordingMs = 15_000L,
        )

        assertEquals(listOf(ClipRange(0L, 5_000L)), plan)
    }

    @Test
    fun `short sure call beats long unsure ones`() {
        val unsure = listOf(10_000L, 40_000L, 70_000L).flatMap { start ->
            (0L until 4L).map { FragmentRange(start + it * 3_000L, start + it * 3_000L + 3_000L, 0.3f) }
        }
        val plan = planByConfidence(*unsure.toTypedArray(), FragmentRange(100_000L, 103_000L, 0.95f))

        assertEquals(ClipRange(99_000L, 104_000L), plan.first())
        assertEquals(3, plan.size)
    }

    @Test
    fun `surest window is kept when its neighbours reach past the clip`() {
        val plan = planByConfidence(
            FragmentRange(18_000L, 21_000L, 0.95f),
            FragmentRange(22_000L, 27_000L, 0.6f),
            FragmentRange(27_000L, 32_000L, 0.6f),
        )

        assertEquals(ClipRange(17_000L, 28_000L), plan.first())
    }

    @Test
    fun `windows without confidence come after the ones that have it`() {
        val plan = planByConfidence(FragmentRange(10_000L, 13_000L), FragmentRange(60_000L, 63_000L, 0.26f))

        assertEquals(listOf(ClipRange(59_000L, 64_000L), ClipRange(9_000L, 14_000L)), plan)
    }

    // Rumble of cars and wind

    /** [db] louder than usual in [loudMs], quiet elsewhere. */
    private fun rumble(loudMs: LongRange, db: Float) =
        RumbleProfile(FloatArray(400) { if (it * 500L in loudMs) db else 0f })

    @Test
    fun `clip starts after the car when the bird is heard just as well later`() {
        val singing = (0L until 16L).map { FragmentRange(30_000L + it * 1_000L, 33_000L + it * 1_000L, 0.8f) }

        val plan = planByConfidence(*singing.toTypedArray(), rumble = rumble(28_000L..34_500L, db = 25f))

        assertTrue("clip ${plan.first()} still holds the car", plan.first().startMs >= 34_000L)
    }

    @Test
    fun `quiet place wins over an equally sure one under a car`() {
        val plan = planByConfidence(
            FragmentRange(10_000L, 13_000L, 0.85f),
            FragmentRange(60_000L, 63_000L, 0.8f),
            rumble = rumble(9_000L..14_000L, db = 20f),
        )

        assertEquals(ClipRange(59_000L, 64_000L), plan.first())
    }

    @Test
    fun `sure call under a car still beats a doubtful quiet one`() {
        val plan = planByConfidence(
            FragmentRange(10_000L, 13_000L, 0.95f),
            FragmentRange(60_000L, 63_000L, 0.3f),
            rumble = rumble(9_000L..14_000L, db = 15f),
        )

        assertEquals(ClipRange(9_000L, 14_000L), plan.first())
    }

    @Test
    fun `slight rumble changes nothing`() {
        val plan = planByConfidence(
            FragmentRange(10_000L, 13_000L, 0.85f),
            FragmentRange(60_000L, 63_000L, 0.8f),
            rumble = rumble(9_000L..14_000L, db = 5f),
        )

        assertEquals(ClipRange(9_000L, 14_000L), plan.first())
    }

    // peakSpectrogramWindow

    @Test
    fun `peakSpectrogramWindow shows the most confident part, not the densest`() {
        val clip = ClipRange(0L, 15_000L)
        val ranges = listOf(
            FragmentRange(1_000L, 4_000L, 0.3f),
            FragmentRange(1_500L, 4_500L, 0.3f),
            FragmentRange(2_000L, 5_000L, 0.3f),
            FragmentRange(11_000L, 14_000L, 0.9f),
        )

        assertEquals(ClipRange(5_000L, 15_000L), ClipPlanner.peakSpectrogramWindow(clip, ranges, RumbleProfile.NONE))
    }

    @Test
    fun `peakSpectrogramWindow returns full clip when clip is shorter than MAX_SPECTROGRAM_S`() {
        val clip = ClipRange(0L, 8_000L)
        val ranges = listOf(FragmentRange(2_000L, 5_000L))
        assertEquals(clip, ClipPlanner.peakSpectrogramWindow(clip, ranges, RumbleProfile.NONE))
    }

    @Test
    fun `peakSpectrogramWindow returns clip-centred 10s window when no fragment ranges intersect`() {
        val clip = ClipRange(0L, 60_000L)
        val result = ClipPlanner.peakSpectrogramWindow(clip, emptyList(), RumbleProfile.NONE)
        assertEquals(10_000L, result.durationMs)
        assertEquals(25_000L, result.startMs)
        assertEquals(35_000L, result.endMs)
    }

    @Test
    fun `peakSpectrogramWindow centres on densest 10s region`() {
        // 60 s clip with one outlier at t≈6 s and five tightly-packed ranges
        // spanning 42–49 s. The 10 s window must cover the whole 42–49 s
        // cluster (median tiebreak straddles its geometric centre).
        val clip = ClipRange(0L, 60_000L)
        val ranges = listOf(
            FragmentRange(5_000L, 8_000L), // outlier
            FragmentRange(42_000L, 45_000L), // dense cluster start
            FragmentRange(45_000L, 48_000L),
            FragmentRange(43_000L, 46_000L),
            FragmentRange(44_000L, 47_000L),
            FragmentRange(46_000L, 49_000L),
        )
        val result = ClipPlanner.peakSpectrogramWindow(clip, ranges, RumbleProfile.NONE)
        assertEquals(10_000L, result.durationMs)
        assertTrue("window starts no later than 42 s", result.startMs <= 42_000L)
        assertTrue("window ends no earlier than 49 s", result.endMs >= 49_000L)
    }
}
