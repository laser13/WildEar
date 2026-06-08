package com.sound2inat.app.ui.photos

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.sound2inat.app.permissions.Permission
import com.sound2inat.app.permissions.PermissionStatus
import com.sound2inat.app.permissions.PermissionsController
import com.sound2inat.location.LocationProvider
import com.sound2inat.storage.ImageImporter
import com.sound2inat.storage.PhotoDraftRepository
import com.sound2inat.storage.PhotoObservationFileStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

data class PhotoCaptureGateUiState(
    val canBindCamera: Boolean = false,
    val showCameraPermissionDenied: Boolean = false,
    val isExistingDraft: Boolean = false,
    val draftId: String? = null,
    val photoCount: Int = 0,
    val doneEnabled: Boolean = false,
    val lastThumbnailPath: String? = null,
    val error: String? = null,
)

data class PreparedPhotoCapture(
    val photoId: String,
    val file: File,
)

@HiltViewModel
class PhotoCaptureViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val repo: PhotoDraftRepository,
    private val fileStore: PhotoObservationFileStore,
    private val locationProvider: LocationProvider,
    private val imageImporter: ImageImporter,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {
    @Inject constructor(
        savedStateHandle: SavedStateHandle,
        repo: PhotoDraftRepository,
        fileStore: PhotoObservationFileStore,
        locationProvider: LocationProvider,
        imageImporter: ImageImporter,
    ) : this(
        savedStateHandle = savedStateHandle,
        repo = repo,
        fileStore = fileStore,
        locationProvider = locationProvider,
        imageImporter = imageImporter,
        nowMs = { System.currentTimeMillis() },
    )

    private val _state = MutableStateFlow(PhotoCaptureGateUiState())
    val state: StateFlow<PhotoCaptureGateUiState> = _state.asStateFlow()
    private var initialized = false
    private val saveMutex = Mutex()

    suspend fun initWithPermissions(permissions: PermissionsController) {
        if (initialized) return
        initialized = true
        if (permissions.statuses.value[Permission.CAMERA] == PermissionStatus.GRANTED) {
            ensureDraft()
            return
        }

        val result = permissions.request(setOf(Permission.CAMERA))
        if (result[Permission.CAMERA] == PermissionStatus.GRANTED) {
            ensureDraft()
        } else {
            _state.value = PhotoCaptureGateUiState(showCameraPermissionDenied = true)
        }
    }

    fun openAppSettings(permissions: PermissionsController) {
        permissions.openAppSettings()
    }

    fun prepareOutputFile(): PreparedPhotoCapture {
        val draftId = checkNotNull(_state.value.draftId) { "photo draft is not ready yet" }
        val photoId = UUID.randomUUID().toString()
        return PreparedPhotoCapture(
            photoId = photoId,
            file = fileStore.newPhotoFile(draftId, photoId),
        )
    }

    suspend fun onPhotoSaved(
        photoId: String,
        file: File,
        width: Int?,
        height: Int?,
    ) = saveMutex.withLock {
        val draftId = checkNotNull(_state.value.draftId) { "photo draft is not ready yet" }
        val bounds = readImageBounds(file)
        repo.addImage(
            draftId = draftId,
            photoId = photoId,
            imageFile = file,
            takenAtUtcMs = nowMs(),
            width = width ?: bounds?.first,
            height = height ?: bounds?.second,
        )
        val newCount = _state.value.photoCount + 1
        _state.value = _state.value.copy(
            photoCount = newCount,
            doneEnabled = newCount > 0,
            lastThumbnailPath = file.absolutePath,
            error = null,
        )
    }

    /**
     * Imports photos picked from the gallery. Each uri is copied into a fresh file
     * and then routed through [onPhotoSaved] (which reads bounds + persists). A
     * failed copy is skipped and [importErrorMessage] is surfaced after the full batch;
     * the remaining items continue regardless.
     */
    suspend fun onImagesImported(uris: List<Uri>, importErrorMessage: String) {
        val draftId = checkNotNull(_state.value.draftId) { "photo draft is not ready yet" }
        var hadError = false
        for (uri in uris) {
            val photoId = UUID.randomUUID().toString()
            val file = fileStore.newPhotoFile(draftId, photoId)
            try {
                imageImporter.copyToFile(uri, file)
            } catch (e: IOException) {
                file.delete()
                hadError = true
                continue
            }
            onPhotoSaved(photoId = photoId, file = file, width = null, height = null)
        }
        if (hadError) {
            _state.value = _state.value.copy(error = importErrorMessage)
        }
    }

    fun onPhotoCaptureFailed(photoId: String, file: File, message: String) {
        file.delete()
        _state.value = _state.value.copy(error = message)
    }

    suspend fun discardIfEmpty() {
        val draftId = _state.value.draftId ?: return
        if (_state.value.photoCount == 0) {
            repo.deleteDraft(draftId)
        }
    }

    suspend fun discardDraft() {
        val draftId = _state.value.draftId ?: return
        repo.deleteDraft(draftId)
    }

    fun hasPhotos(): Boolean = _state.value.photoCount > 0

    private suspend fun ensureDraft() {
        val existingDraftId = savedStateHandle.get<String>("draftId")
        if (!existingDraftId.isNullOrBlank()) {
            val existing = repo.observeWithImages(existingDraftId).first()
            val photoCount = existing?.images?.size ?: 0
            _state.value = PhotoCaptureGateUiState(
                canBindCamera = true,
                isExistingDraft = true,
                draftId = existingDraftId,
                photoCount = photoCount,
                doneEnabled = photoCount > 0,
                lastThumbnailPath = existing?.images?.lastOrNull()?.photoPath,
            )
            return
        }

        val fix = runCatching { locationProvider.getCurrent(timeoutMs = 3_000) }.getOrNull()
        val draftId = repo.createDraft(
            observedAtUtcMs = nowMs(),
            latitude = fix?.latitude,
            longitude = fix?.longitude,
            accuracyMeters = fix?.accuracyMeters,
        )
        _state.value = PhotoCaptureGateUiState(canBindCamera = true, draftId = draftId)
    }

    private fun readImageBounds(file: File): Pair<Int, Int>? {
        return readPhotoImageBounds(file.absolutePath)?.let { it.width to it.height }
    }
}
