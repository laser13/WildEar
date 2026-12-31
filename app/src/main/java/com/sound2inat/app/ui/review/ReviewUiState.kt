package com.sound2inat.app.ui.review

import com.sound2inat.audio.RumbleProfile
import com.sound2inat.inat.ClipPlanner
import com.sound2inat.inat.ClipRange
import com.sound2inat.inat.ObservationDetail
import com.sound2inat.inference.FragmentRange
import com.sound2inat.inference.RegionalStatus
import com.sound2inat.storage.DraftPhotoEntity
import com.sound2inat.storage.DraftStatus
import java.io.File

data class SpeciesRow(
    val detectionId: Long,
    val taxonScientificName: String,
    val taxonCommonName: String?,
    val maxConfidence: Float,
    val detectedWindows: Int,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val isSelected: Boolean,
    /** `modelId → maxConfidence` per source. Empty for legacy single-model rows. */
    val confidenceBySource: Map<String, Float> = emptyMap(),
    /** iNaturalist default_photo.medium_url; null until fetched or if unavailable. */
    val taxonPhotoUrl: String? = null,
    /** Regional presence status from iNaturalist; null until annotation runs. */
    val regionalStatus: RegionalStatus? = null,
    val observationDetailState: ObservationDetailLoadState = ObservationDetailLoadState.NotLoaded,
    /** Per-window detection time ranges, sorted by startMs. Empty for legacy rows. */
    val fragmentRanges: List<FragmentRange> = emptyList(),
    /** Whether the habitat photo strip should be included for this species in the iNat submission. */
    val includeHabitatPhoto: Boolean = true,
    /** User said this species was not there: hidden from the list and the track, never uploaded. */
    val isRejected: Boolean = false,
)

data class InatObsEntry(
    val scientificName: String,
    val observationId: Long,
    val url: String,
)

/**
 * Observation row that exists on iNat but has not been marked COMPLETE
 * in the local DB. Surfaced in [IncompleteObservationsBanner] (Compose,
 * Task 4) on the Review screen with a "Delete on iNat and recreate" action.
 */
data class IncompleteObsEntry(
    val rowId: Long,
    val observationId: Long,
    val scientificName: String,
    val url: String,
)

data class ReviewUiState(
    val draftId: String,
    val status: DraftStatus = DraftStatus.PENDING_INFERENCE,
    val recordedAtUtcMs: Long = 0L,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val durationMs: Long = 0L,
    val audioPath: String? = null,
    val inferenceProgress: Float? = null,
    val inferenceError: String? = null,
    val species: List<SpeciesRow> = emptyList(),
    val playback: PlaybackState = PlaybackState.Idle,
    val processingProfile: ReviewProcessingProfile = ReviewProcessingProfile.Default,
    val visualsLoading: Boolean = false,
    val visualsError: String? = null,
    /** Persisted observations attached to this draft from prior submissions. */
    val inatObservations: List<InatObsEntry> = emptyList(),
    val inatSubmission: InatSubmissionState = InatSubmissionState.Idle,
    val submissionProgress: com.sound2inat.inat.SubmissionProgress? = null,
    /**
     * Scientific names of the species this submission is uploading, captured
     * at the moment [ReviewViewModel.submitToINaturalist] starts. The Review
     * screen renders the per-species progress checklist from this list rather
     * than from [species], so concurrent edits to the selection during upload
     * cannot corrupt the displayed row order. Null when no submission is in
     * flight.
     */
    val pendingSubmissionSpecies: List<String>? = null,
    val incompleteObservations: List<IncompleteObsEntry> = emptyList(),
    /** Observation row ids currently being deleted by [ReviewViewModel.retryIncomplete]. */
    val retryingIncomplete: Set<Long> = emptySet(),
    /** Last failure message from [ReviewViewModel.retryIncomplete]; cleared on next attempt. */
    val retryIncompleteError: String? = null,
    /**
     * True when the Perch model artifact is installed (Ready). Drives whether
     * the "Perch" option in the pull-to-refresh model picker is enabled —
     * results always merge into existing detections, so we no longer block
     * a second Perch run.
     */
    val isPerchInstalled: Boolean = false,
    /**
     * Progress fraction of the on-demand Perch run, or null when not running.
     * Mutually exclusive with [inferenceProgress] in practice — UI only shows
     * one progress block at a time.
     */
    val perchProgress: Float? = null,
    /** Last failure message from a Perch reanalysis run, cleared on next start. */
    val perchError: String? = null,
    /** Habitat photos attached to this draft, ordered by capture time. */
    val habitatPhotos: List<DraftPhotoEntity> = emptyList(),
    /** Position in the inference queue (0 = next up). Null when not queued. */
    val queuePosition: Int? = null,
    /** Estimated wait time in ms before this job starts. Null when not queued. */
    val estimatedWaitMs: Long? = null,
    /** Last error message from a queued inference job. Null when no error. */
    val queueError: String? = null,
    /** Which export action is currently running; null when idle. Drives button spinner state. */
    val exportingAction: ExportingAction? = null,
    /**
     * One-shot export side-effect. Composable must call `vm.consumeExportEffect()`
     * BEFORE executing the side effect (before startActivity or showSnackbar).
     */
    val exportEffect: ReviewExportEffect? = null,
    /** Species whose upload clips are previewed: the last one ticked (see [clipPreview]). */
    val clipFocusId: Long? = null,
    /** Rumble of cars and wind along the recording; null until measured. */
    val rumble: RumbleProfile? = null,
) {
    /**
     * [incompleteObservations] minus the species that the in-flight submission
     * is currently uploading. During a live submission a row is legitimately
     * INCOMPLETE in the window between the `Persisting` step and the final
     * `markComplete` (see [com.sound2inat.inat.INatSubmitter]); surfacing it in
     * the banner would falsely tell the user the upload was *interrupted* while
     * it is actively running. We therefore hide rows for species in
     * [pendingSubmissionSpecies] only while [inatSubmission] is [InatSubmissionState.InProgress];
     * genuinely stuck rows from a prior interrupted run (not part of the current
     * batch) stay visible so the recreate action remains reachable.
     */
    val visibleIncompleteObservations: List<IncompleteObsEntry>
        get() = if (inatSubmission is InatSubmissionState.InProgress) {
            val uploading = pendingSubmissionSpecies?.toSet().orEmpty()
            incompleteObservations.filterNot { it.scientificName in uploading }
        } else {
            incompleteObservations
        }
}

/** The clips [com.sound2inat.inat.INatSubmitter] will upload for one ticked species. */
data class ClipPreview(val detectionId: Long, val clips: List<ClipRange>)

/** False while [scientificName] is part of the running upload: un-ticking it then would not stop it. */
fun ReviewUiState.canReject(scientificName: String): Boolean =
    !(inatSubmission is InatSubmissionState.InProgress && scientificName in pendingSubmissionSpecies.orEmpty())

/**
 * Focused species if still ticked, else the first ticked one; null when nothing (not yet uploaded) is ticked.
 * Has no clips until [ReviewUiState.rumble] is measured: the upload may choose others.
 */
fun ReviewUiState.clipPreview(): ClipPreview? {
    // Uploaded species stay ticked but will not be uploaded again: no clips to preview for them.
    val uploaded = inatObservations.mapTo(HashSet()) { it.scientificName }
    val candidates = species.filter { it.isSelected && it.taxonScientificName !in uploaded }
    val row = candidates.firstOrNull { it.detectionId == clipFocusId }
        ?: candidates.firstOrNull()
        ?: return null
    val measured = rumble ?: return ClipPreview(row.detectionId, emptyList())
    // Runs inside composition: a stored duration shorter than the detections (wall-clock drift during
    // recording) can make ClipPlanner throw, which would crash the screen on every open.
    val clips = runCatching {
        ClipPlanner.plan(row.fragmentRanges, row.firstSeenMs, row.lastSeenMs, durationMs, measured)
    }.getOrDefault(emptyList())
    return ClipPreview(row.detectionId, clips)
}

/** What the empty upload-clip row says instead of clips. */
enum class ClipHint { TICK_A_SPECIES, ALL_UPLOADED }

fun ReviewUiState.clipHint(): ClipHint? = when {
    clipPreview() != null -> null
    species.any { it.isSelected } -> ClipHint.ALL_UPLOADED
    else -> ClipHint.TICK_A_SPECIES
}

sealed interface PlaybackState {
    data object Idle : PlaybackState
    data class Playing(val positionMs: Long) : PlaybackState
    data class Paused(val positionMs: Long) : PlaybackState
    data class Error(val message: String) : PlaybackState
}

sealed interface InatSubmissionState {
    data object Idle : InatSubmissionState
    data object InProgress : InatSubmissionState
    data object NeedsInteractiveLogin : InatSubmissionState
    data class Done(val urls: List<String>) : InatSubmissionState
    data class Failed(val message: String) : InatSubmissionState
}

sealed interface ObservationDetailLoadState {
    data object NotLoaded : ObservationDetailLoadState
    data object Loading : ObservationDetailLoadState
    data class Loaded(val detail: ObservationDetail) : ObservationDetailLoadState
    data class Error(val message: String) : ObservationDetailLoadState
}

sealed interface ExportingAction {
    data object FullRecordingShare : ExportingAction
    data object FullRecordingSave : ExportingAction
    data class SpeciesClipShare(val detectionId: Long) : ExportingAction
    data class SpeciesClipSave(val detectionId: Long) : ExportingAction
}

sealed interface ReviewExportEffect {
    data class ShareAudioFile(val file: File, val shareText: String? = null) : ReviewExportEffect
    data class ShowSnackbar(val message: String) : ReviewExportEffect
}
