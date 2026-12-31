package com.sound2inat.app.ui.review

import com.google.common.truth.Truth.assertThat
import com.sound2inat.audio.RumbleProfile
import com.sound2inat.inat.ClipRange
import com.sound2inat.inference.FragmentRange
import org.junit.Test

class ClipPreviewTest {

    private fun row(id: Long, selected: Boolean = true, ranges: List<FragmentRange> = listOf(FragmentRange(0, 3_000))) =
        SpeciesRow(
            detectionId = id,
            taxonScientificName = "Species $id",
            taxonCommonName = null,
            maxConfidence = 0.9f,
            detectedWindows = ranges.size,
            firstSeenMs = ranges.first().startMs,
            lastSeenMs = ranges.last().endMs,
            isSelected = selected,
            fragmentRanges = ranges,
        )

    @Test
    fun `preview shows the clips the upload will use`() {
        val state = ReviewUiState(
            draftId = "d",
            durationMs = 120_000L,
            rumble = RumbleProfile.NONE,
            species = listOf(row(1, ranges = listOf(FragmentRange(0, 3_000), FragmentRange(60_000, 63_000)))),
        )

        assertThat(state.clipPreview()?.clips)
            .containsExactly(ClipRange(0, 4_000), ClipRange(59_000, 64_000)).inOrder()
    }

    @Test
    fun `preview avoids rumble like the upload does`() {
        val ranges = listOf(FragmentRange(1_000, 4_000, 0.85f), FragmentRange(60_000, 63_000, 0.8f))
        val state = ReviewUiState(
            draftId = "d",
            durationMs = 120_000L,
            rumble = RumbleProfile(FloatArray(20) { 20f }),
            species = listOf(row(1, ranges = ranges)),
        )

        assertThat(state.clipPreview()?.clips)
            .containsExactly(ClipRange(59_000, 64_000), ClipRange(0, 5_000)).inOrder()
    }

    @Test
    fun `no clips are shown until rumble is measured`() {
        val state = ReviewUiState(draftId = "d", durationMs = 120_000L, species = listOf(row(1)))

        assertThat(state.clipPreview()?.clips).isEmpty()
        assertThat(state.clipHint()).isNull()
    }

    @Test
    fun `preview follows the focused species and falls back to another ticked one`() {
        val base = ReviewUiState(
            draftId = "d",
            durationMs = 120_000L,
            species = listOf(row(1), row(2), row(3, selected = false)),
        )

        assertThat(base.copy(clipFocusId = 2L).clipPreview()?.detectionId).isEqualTo(2L)
        assertThat(base.copy(clipFocusId = 3L).clipPreview()?.detectionId).isEqualTo(1L)
    }

    @Test
    fun `species already uploaded get no preview`() {
        val state = ReviewUiState(
            draftId = "d",
            durationMs = 120_000L,
            species = listOf(row(1)),
            inatObservations = listOf(InatObsEntry("Species 1", observationId = 5L, url = "https://inat/5")),
        )

        assertThat(state.clipPreview()).isNull()
    }

    @Test
    fun `hint asks to tick a species when nothing is ticked`() {
        val state = ReviewUiState(draftId = "d", durationMs = 120_000L, species = listOf(row(1, selected = false)))

        assertThat(state.clipHint()).isEqualTo(ClipHint.TICK_A_SPECIES)
    }

    @Test
    fun `hint says everything ticked is uploaded`() {
        val state = ReviewUiState(
            draftId = "d",
            durationMs = 120_000L,
            species = listOf(row(1), row(2, selected = false)),
            inatObservations = listOf(InatObsEntry("Species 1", observationId = 5L, url = "https://inat/5")),
        )

        assertThat(state.clipHint()).isEqualTo(ClipHint.ALL_UPLOADED)
    }

    @Test
    fun `no hint while clips are previewed`() {
        val state = ReviewUiState(draftId = "d", durationMs = 120_000L, species = listOf(row(1)))

        assertThat(state.clipHint()).isNull()
    }

    @Test
    fun `no preview when nothing is ticked`() {
        val state = ReviewUiState(draftId = "d", durationMs = 120_000L, species = listOf(row(1, selected = false)))

        assertThat(state.clipPreview()).isNull()
    }

    @Test
    fun `duration shorter than the detections yields no clips instead of crashing`() {
        val state = ReviewUiState(
            draftId = "d",
            durationMs = 3_000L,
            rumble = RumbleProfile.NONE,
            species = listOf(row(1, ranges = listOf(FragmentRange(5_000, 8_000)))),
        )

        assertThat(state.clipPreview()?.clips).isEmpty()
    }

    @Test
    fun `a species already being uploaded cannot be rejected`() {
        val uploading = ReviewUiState(
            draftId = "d",
            inatSubmission = InatSubmissionState.InProgress,
            pendingSubmissionSpecies = listOf("Species 1"),
        )

        assertThat(uploading.canReject("Species 1")).isFalse()
        assertThat(uploading.canReject("Species 2")).isTrue()
        assertThat(ReviewUiState(draftId = "d").canReject("Species 1")).isTrue()
    }
}
