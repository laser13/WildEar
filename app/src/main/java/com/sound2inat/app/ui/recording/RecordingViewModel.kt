package com.sound2inat.app.ui.recording

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sound2inat.app.permissions.Permission
import com.sound2inat.app.permissions.PermissionStatus
import com.sound2inat.app.permissions.PermissionsController
import com.sound2inat.app.recording.GpsFix
import com.sound2inat.app.recording.LiveDetection
import com.sound2inat.app.recording.RecordingController
import com.sound2inat.app.recording.RecordingServiceLauncher
import com.sound2inat.app.recording.RecordingSessionState
import com.sound2inat.app.ui.FILE_PROVIDER_AUTHORITY
import com.sound2inat.storage.DraftPhotoDao
import com.sound2inat.storage.DraftPhotoEntity
import com.sound2inat.storage.ImageImporter
import com.sound2inat.storage.PhotoFileStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class RecordingViewModel(
    private val controller: RecordingController,
    private val launcher: RecordingServiceLauncher,
    private val appContext: Context,
    private val photoDao: DraftPhotoDao,
    private val photoStore: PhotoFileStore,
    private val imageImporter: ImageImporter,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    @Inject constructor(
        controller: RecordingController,
        launcher: RecordingServiceLauncher,
        @ApplicationContext appContext: Context,
        photoDao: DraftPhotoDao,
        photoStore: PhotoFileStore,
        imageImporter: ImageImporter,
    ) : this(
        controller = controller,
        launcher = launcher,
        appContext = appContext,
        photoDao = photoDao,
        photoStore = photoStore,
        imageImporter = imageImporter,
        ioDispatcher = Dispatchers.IO,
    )

    private var perms: PermissionsController? = null

    /**
     * Called by the screen before [start], again after every Activity
     * recreation. The controller comes from
     * [com.sound2inat.app.permissions.LocalPermissionsController] and cannot be
     * injected via Hilt; it dies with its Activity, so the latest one wins.
     */
    fun initWithPermissions(p: PermissionsController) {
        perms = p
    }

    val hasCamera: Boolean = true

    private val permissionError = MutableStateFlow<String?>(null)
    private val _photoCount = MutableStateFlow(0)

    // Photos buffered during recording; flushed to DB once Draft row exists (on Done).
    private val pendingPhotos = mutableListOf<DraftPhotoEntity>()

    // In-flight gallery-import jobs. flushPendingPhotos() awaits these so a Done
    // transition can't flush before a still-copying import has been buffered.
    private val importJobs = mutableListOf<Job>()

    // True once this VM instance has observed at least one Recording state, meaning
    // the controller is running a session we started. Without this guard, a stale
    // Done(prevId) left in the singleton controller would fire onDone immediately
    // on the next navigation to RecordingScreen, sending the user to the wrong draft.
    private var hasSeenRecording = false

    val state: StateFlow<RecordingUiState> = combine(
        controller.state,
        permissionError,
        _photoCount,
    ) { session, error, photoCount ->
        if (session is RecordingSessionState.Recording) hasSeenRecording = true
        val uiState = error?.let { RecordingUiState.Error(it) } ?: session.toUiState(photoCount)
        if (!hasSeenRecording && uiState is RecordingUiState.Done) RecordingUiState.Idle else uiState
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RecordingUiState.Idle)

    init {
        viewModelScope.launch {
            controller.state.collect { s ->
                when (s) {
                    is RecordingSessionState.Done -> flushPendingPhotos()
                    is RecordingSessionState.Idle -> discardPendingPhotos()
                    else -> Unit
                }
            }
        }
    }

    val rmsHistory: StateFlow<FloatArray> = controller.rmsHistory
    val audioBlocks: SharedFlow<FloatArray> = controller.audioBlocks
    val sampleRateHz: Int get() = controller.sampleRateHz

    fun start() {
        // The screen calls start() again after a rotation or other config change.
        if (controller.state.value is RecordingSessionState.Recording) return
        hasSeenRecording = false // reset so the Done guard works for this session
        viewModelScope.launch {
            val p = checkNotNull(perms) { "initWithPermissions must be called before start()" }
            val granted = p.request(RECORDING_PERMISSIONS)
            if (granted[Permission.RECORD_AUDIO] != PermissionStatus.GRANTED) {
                permissionError.value = "Microphone permission required."
                return@launch
            }
            permissionError.value = null
            launcher.start(appContext)
        }
    }

    fun stop() {
        launcher.stop(appContext)
    }

    fun cancel() {
        launcher.cancel(appContext)
    }

    data class PreparedCapture(val uri: Uri, val filePath: String)

    fun preparePhotoCapture(draftId: String, photoId: String): PreparedCapture {
        val file = photoStore.newPhotoFile(draftId, photoId)
        val uri = FileProvider.getUriForFile(
            appContext,
            FILE_PROVIDER_AUTHORITY,
            file,
        )
        return PreparedCapture(uri = uri, filePath = file.absolutePath)
    }

    fun onPhotoTaken(draftId: String, photoId: String, photoPath: String) {
        pendingPhotos.add(
            DraftPhotoEntity(
                id = photoId,
                draftId = draftId,
                photoPath = photoPath,
                takenAtMs = System.currentTimeMillis(),
            ),
        )
        _photoCount.update { it + 1 }
    }

    fun onPhotoCancelled(draftId: String, photoId: String) {
        photoStore.newPhotoFile(draftId, photoId).delete()
    }

    /**
     * Imports gallery photos during recording. Mirrors [onPhotoTaken]: each copied
     * file is buffered in [pendingPhotos] and flushed to `draft_photos` on Done.
     * Launched on [viewModelScope] (main); the copy itself switches to IO inside
     * [ImageImporter], so the [pendingPhotos] mutation stays on the main thread.
     * The job is tracked in [importJobs] so [flushPendingPhotos] can await it.
     */
    fun onImagesImported(draftId: String, uris: List<Uri>) {
        val job = viewModelScope.launch {
            for (uri in uris) {
                val photoId = UUID.randomUUID().toString()
                val file = photoStore.newPhotoFile(draftId, photoId)
                try {
                    imageImporter.copyToFile(uri, file)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    file.delete()
                    throw e
                } catch (e: IOException) {
                    file.delete()
                    continue
                }
                onPhotoTaken(draftId, photoId, file.absolutePath)
            }
        }
        importJobs.add(job)
        job.invokeOnCompletion { importJobs.remove(job) }
    }

    private suspend fun flushPendingPhotos() {
        importJobs.toList().joinAll()
        if (pendingPhotos.isEmpty()) return
        val toInsert = pendingPhotos.toList()
        pendingPhotos.clear()
        withContext(ioDispatcher) { toInsert.forEach { photoDao.insert(it) } }
    }

    private fun discardPendingPhotos() {
        importJobs.forEach { it.cancel() }
        importJobs.clear()
        val toDiscard = pendingPhotos.toList()
        pendingPhotos.clear()
        toDiscard.forEach { photoStore.newPhotoFile(it.draftId, it.id).delete() }
    }

    private fun RecordingSessionState.toUiState(photoCount: Int = 0): RecordingUiState = when (this) {
        RecordingSessionState.Idle -> RecordingUiState.Idle
        is RecordingSessionState.Recording -> RecordingUiState.Recording(
            draftId = draftId,
            elapsedMs = elapsedMs,
            rms = rms,
            gps = toGpsStatus(gpsFix, locationTimedOut),
            warningSoftLimit = warningSoftLimit,
            liveCards = detections.map { it.toLiveCard() },
            backlogWindows = backlogWindows,
            habitatPhotoCount = photoCount,
        )
        is RecordingSessionState.Done -> RecordingUiState.Done(draftId)
        is RecordingSessionState.Error -> RecordingUiState.Error(message)
    }

    private fun toGpsStatus(fix: GpsFix?, timedOut: Boolean): GpsStatus = when {
        fix != null -> GpsStatus.Fix(fix.latitude, fix.longitude, fix.accuracyMeters)
        timedOut -> GpsStatus.NoFix
        else -> GpsStatus.Acquiring
    }

    private fun LiveDetection.toLiveCard(): LiveCard = LiveCard(
        scientificName = scientificName,
        commonName = commonName,
        count = count,
        peakConfidence = peakConfidence,
        firstSeenMs = firstSeenMs,
        lastSeenMs = lastSeenMs,
        regionalStatus = regionalStatus,
    )

    private companion object {
        val RECORDING_PERMISSIONS = setOf(
            Permission.RECORD_AUDIO,
            Permission.ACCESS_FINE_LOCATION,
            Permission.POST_NOTIFICATIONS,
        )
    }
}
