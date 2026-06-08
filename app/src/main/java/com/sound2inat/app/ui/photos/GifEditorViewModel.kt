package com.sound2inat.app.ui.photos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sound2inat.gif.GifRequest
import com.sound2inat.gif.GifResult
import com.sound2inat.gif.GifTooLargeException
import com.sound2inat.storage.PhotoDraftRepository
import com.sound2inat.storage.PhotoObservationFileStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.min

const val INAT_MAX_PHOTO_BYTES = 20L * 1024 * 1024

data class GifEditorUiState(
    val clipMs: Long = 0L,
    val windowMs: Long = 0L,
    val startMs: Long = 0L,
    val cropLeftPx: Int = 0,
    val cropTopPx: Int = 0,
    val cropSizePx: Int = 0,
    val frameWidthPx: Int = 0,
    val frameHeightPx: Int = 0,
    val isRendering: Boolean = false,
    val doneGifPath: String? = null,
    val error: GifEditorError? = null,
) {
    /** Guards the Create button: crop must be initialised and not mid-render. */
    val canCreate: Boolean get() = cropSizePx > 0 && !isRendering
}

enum class GifEditorError { TOO_LARGE, ENCODE_FAILED }

class GifEditorViewModel(
    private val repo: PhotoDraftRepository,
    private val fileStore: PhotoObservationFileStore,
    private val videoPath: String,
    private val draftId: String,
    clipDurationMs: () -> Long,
    frameWidthPx: Int,
    frameHeightPx: Int,
    private val encode: suspend (GifRequest, File) -> GifResult,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {
    private val _state: MutableStateFlow<GifEditorUiState>
    val state: StateFlow<GifEditorUiState> get() = _state.asStateFlow()

    init {
        val clip = clipDurationMs()
        // Default crop = the largest centred square that fits the upright frame. This guarantees
        // cropSizePx > 0 so createGif() never divides by zero even if the user never touches the crop.
        val side = min(frameWidthPx, frameHeightPx).coerceAtLeast(1)
        _state = MutableStateFlow(
            GifEditorUiState(
                clipMs = clip,
                windowMs = gifWindowMs(clip),
                cropLeftPx = (frameWidthPx - side) / 2,
                cropTopPx = (frameHeightPx - side) / 2,
                cropSizePx = side,
                frameWidthPx = frameWidthPx,
                frameHeightPx = frameHeightPx,
            ),
        )
    }

    fun moveWindow(startMs: Long) {
        val s = _state.value
        _state.value = s.copy(startMs = clampWindowStart(startMs, s.clipMs, s.windowMs))
    }

    fun setCrop(left: Int, top: Int, size: Int) {
        _state.value = _state.value.copy(cropLeftPx = left, cropTopPx = top, cropSizePx = size)
    }

    fun createGif() {
        val current = _state.value
        if (current.isRendering || !current.canCreate) return
        _state.value = current.copy(isRendering = true, error = null)
        viewModelScope.launch {
            val s = _state.value
            val photoId = UUID.randomUUID().toString()
            val target = fileStore.gifFile(draftId, photoId)
            val req = GifRequest(
                videoPath = videoPath,
                startMs = s.startMs,
                windowMs = s.windowMs,
                cropLeftPx = s.cropLeftPx,
                cropTopPx = s.cropTopPx,
                cropSizePx = s.cropSizePx,
            )
            try {
                val result = encode(req, target)
                repo.addImage(
                    draftId = draftId,
                    photoId = photoId,
                    imageFile = result.file,
                    takenAtUtcMs = nowMs(),
                    width = result.params.sizePx,
                    height = result.params.sizePx,
                    mimeType = "image/gif",
                )
                File(videoPath).delete()
                _state.value = _state.value.copy(isRendering = false, doneGifPath = result.file.absolutePath)
            } catch (e: CancellationException) {
                target.delete()
                throw e // never swallow cancellation
            } catch (e: GifTooLargeException) {
                target.delete()
                _state.value = _state.value.copy(isRendering = false, error = GifEditorError.TOO_LARGE)
            } catch (e: Exception) {
                target.delete()
                _state.value = _state.value.copy(isRendering = false, error = GifEditorError.ENCODE_FAILED)
            }
        }
    }
}
