package com.sound2inat.app.ui.photos

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.sound2inat.app.R
import com.sound2inat.gif.GifEncoder
import com.sound2inat.gif.RetrieverFrameSource
import com.sound2inat.storage.PhotoDraftRepository
import com.sound2inat.storage.PhotoObservationFileStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ──────────────────────────────────────────────────────────────────────────────
// Factory + host HiltViewModel (mirrors ReviewViewModelFactory + ReviewPagerViewModel)
// ──────────────────────────────────────────────────────────────────────────────

@Singleton
class GifEditorViewModelFactory @Inject constructor(
    private val repo: PhotoDraftRepository,
    private val fileStore: PhotoObservationFileStore,
) {
    fun create(videoPath: String, draftId: String): GifEditorViewModel {
        val encoder = GifEncoder(openFrameSource = { path -> RetrieverFrameSource(path) })
        // Read clip duration + upright frame dims once (short-lived retrievers).
        val (w, h) = RetrieverFrameSource(videoPath).use { probe -> probe.frameSize() }
        val clipMs: Long
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoPath)
            clipMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        } finally {
            retriever.release()
        }
        return GifEditorViewModel(
            repo = repo,
            fileStore = fileStore,
            videoPath = videoPath,
            draftId = draftId,
            clipDurationMs = { clipMs },
            frameWidthPx = w,
            frameHeightPx = h,
            encode = { req, target -> encoder.encode(req, target, INAT_MAX_PHOTO_BYTES) },
        )
    }
}

/**
 * Hilt-injectable host VM that owns the factory and reads nav args from [SavedStateHandle].
 * [GifEditorScreen] calls [create] once, keyed on videoPath+draftId, to get the real editor VM.
 */
@HiltViewModel
class GifEditorHostViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    val factory: GifEditorViewModelFactory,
) : ViewModel() {
    val videoPath: String = checkNotNull(savedStateHandle.get<String>("videoPath")) {
        "GIF editor requires videoPath nav arg"
    }
    val draftId: String = checkNotNull(savedStateHandle.get<String>("draftId")) {
        "GIF editor requires draftId nav arg"
    }

    override fun onCleared() {
        super.onCleared()
        // Leaving the editor (Back, or after Save navigated away) — drop the temp recording.
        // commit() already deletes it on success, so this is a no-op then.
        runCatching { java.io.File(videoPath).delete() }
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// Screen composable
// ──────────────────────────────────────────────────────────────────────────────

private const val PREVIEW_FRAME_COUNT = 24
private const val PREVIEW_MAX_PX = 320
private const val MIN_CROP_PX = 64
private const val FRAME_DEBOUNCE_MS = 150L

@Suppress("FunctionNaming", "LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GifEditorScreen(
    onDone: (draftId: String) -> Unit,
    onBack: () -> Unit,
) {
    val hostVm: GifEditorHostViewModel = hiltViewModel()
    var vm by remember { mutableStateOf<GifEditorViewModel?>(null) }
    LaunchedEffect(hostVm.videoPath, hostVm.draftId) {
        vm = withContext(Dispatchers.IO) {
            hostVm.factory.create(hostVm.videoPath, hostVm.draftId)
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }

    val editorVm = vm
    if (editorVm == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return@GifEditorScreen
    }

    val state by editorVm.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.doneGifPath) {
        if (state.doneGifPath != null) onDone(hostVm.draftId)
    }
    val errorTooLarge = stringResource(R.string.gif_error_too_large)
    val errorEncode = stringResource(R.string.gif_error_encode)
    LaunchedEffect(state.error) {
        val err = state.error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(if (err == GifEditorError.TOO_LARGE) errorTooLarge else errorEncode)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.gif_editor_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val resultPath = state.resultGifPath
            if (resultPath != null) {
                GifResultContent(
                    gifPath = resultPath,
                    onSave = editorVm::commit,
                    onRetake = editorVm::retake,
                )
            } else {
                GifEditorContent(state = state, vm = editorVm, videoPath = hostVm.videoPath)
            }
        }
    }
}

/** Result step: shows the rendered GIF animated, with Save / Retake. */
@Suppress("FunctionNaming")
@Composable
private fun ColumnScope.GifResultContent(
    gifPath: String,
    onSave: () -> Unit,
    onRetake: () -> Unit,
) {
    Text(
        text = stringResource(R.string.gif_result_caption),
        style = MaterialTheme.typography.bodyMedium,
    )
    AsyncImage(
        model = File(gifPath),
        contentDescription = stringResource(R.string.gif_result_caption),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(Color.Black),
    )
    Spacer(Modifier.weight(1f))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onRetake, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.gif_result_retake))
        }
        Button(onClick = onSave, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.gif_result_save))
        }
    }
}

/** Editing step: WYSIWYG looping preview of the cropped square + crop gesture + window slider. */
@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun ColumnScope.GifEditorContent(
    state: GifEditorUiState,
    vm: GifEditorViewModel,
    videoPath: String,
) {
    // Extract the window frames once per (start, window) at preview resolution. Crop is applied at
    // draw time, so dragging the crop never re-extracts. Recycle on change/dispose.
    val scope = rememberCoroutineScope()
    var windowFrames by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    DisposableEffect(videoPath, state.startMs, state.windowMs) {
        var produced: List<Bitmap> = emptyList()
        var disposed = false
        val job = scope.launch {
            delay(FRAME_DEBOUNCE_MS) // debounce: a new window cancels this before any decode
            val frames = withContext(Dispatchers.IO) {
                extractWindowFrames(videoPath, state.startMs, state.windowMs)
            }
            if (disposed) {
                frames.forEach { it.recycle() }
            } else {
                produced = frames
                windowFrames = frames
            }
        }
        onDispose {
            disposed = true
            job.cancel()
            val toRecycle = produced
            windowFrames = emptyList() // stop drawing these before recycling
            toRecycle.forEach { it.recycle() }
        }
    }

    // Loop the extracted frames at a rate that makes the loop ≈ the window length.
    var frameIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(windowFrames) {
        if (windowFrames.isEmpty()) return@LaunchedEffect
        val perFrameMs = (state.windowMs / windowFrames.size).coerceIn(40L, 200L)
        while (true) {
            delay(perFrameMs)
            frameIndex = (frameIndex + 1) % windowFrames.size
        }
    }

    var boxPx by remember { mutableStateOf(0) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(Color.Black)
            .onSizeChanged { boxPx = it.width }
            .pointerInput(state.frameWidthPx, state.frameHeightPx, boxPx) {
                if (boxPx <= 0) return@pointerInput
                detectTransformGestures { _, pan, zoom, _ ->
                    val st = vm.state.value
                    val fw = st.frameWidthPx
                    val fh = st.frameHeightPx
                    if (fw <= 0 || fh <= 0) return@detectTransformGestures
                    val perPx = st.cropSizePx.toFloat() / boxPx // source px per screen px
                    val maxSide = min(fw, fh)
                    val newSize = (st.cropSizePx / zoom).roundToInt().coerceIn(min(MIN_CROP_PX, maxSide), maxSide)
                    val cx = st.cropLeftPx + st.cropSizePx / 2f
                    val cy = st.cropTopPx + st.cropSizePx / 2f
                    val ncx = cx - pan.x * perPx
                    val ncy = cy - pan.y * perPx
                    val newLeft = (ncx - newSize / 2f).roundToInt().coerceIn(0, max(0, fw - newSize))
                    val newTop = (ncy - newSize / 2f).roundToInt().coerceIn(0, max(0, fh - newSize))
                    vm.setCrop(newLeft, newTop, newSize)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val frame = windowFrames.getOrNull(frameIndex)
        if (frame != null && state.frameWidthPx > 0) {
            val img = frame.asImageBitmap()
            // The extracted bitmap is the full upright frame scaled down; map the source-pixel crop
            // region into bitmap pixels and blit it to fill the square preview box.
            val previewScale = frame.width.toFloat() / state.frameWidthPx
            val srcLeft = (state.cropLeftPx * previewScale).roundToInt().coerceIn(0, max(0, frame.width - 1))
            val srcTop = (state.cropTopPx * previewScale).roundToInt().coerceIn(0, max(0, frame.height - 1))
            val srcSide = (state.cropSizePx * previewScale).roundToInt()
                .coerceIn(1, min(frame.width - srcLeft, frame.height - srcTop))
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(
                    image = img,
                    srcOffset = IntOffset(srcLeft, srcTop),
                    srcSize = IntSize(srcSide, srcSide),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                )
            }
        } else {
            CircularProgressIndicator()
        }
    }

    Text(
        text = stringResource(R.string.gif_editor_drag_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (state.clipMs > 0) {
        val maxStart = (state.clipMs - state.windowMs).coerceAtLeast(0L)
        Text(
            text = stringResource(
                R.string.gif_editor_window_label,
                "%.1f".format(state.startMs / 1000.0),
                "%.1f".format((state.startMs + state.windowMs) / 1000.0),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        if (maxStart > 0) {
            // Only meaningful when the clip is longer than the GIF window.
            Slider(
                value = state.startMs.toFloat() / maxStart.toFloat(),
                onValueChange = { fraction -> vm.moveWindow((fraction * maxStart).toLong()) },
                enabled = !state.isRendering,
            )
        } else {
            Text(
                text = stringResource(R.string.gif_editor_whole_clip),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Spacer(Modifier.weight(1f))

    if (state.windowMs in 1 until MIN_GIF_WINDOW_MS) {
        Text(
            text = stringResource(R.string.gif_editor_too_short),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }

    if (state.isRendering) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp))
            Text(
                text = stringResource(R.string.gif_editor_rendering),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    } else {
        Button(
            onClick = vm::createGif,
            enabled = state.canCreate,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.gif_editor_create))
        }
    }
}

/** Decodes [PREVIEW_FRAME_COUNT] evenly-spaced upright frames across the window, at preview res. */
private suspend fun extractWindowFrames(videoPath: String, startMs: Long, windowMs: Long): List<Bitmap> {
    val retriever = MediaMetadataRetriever()
    val frames = ArrayList<Bitmap>(PREVIEW_FRAME_COUNT)
    try {
        retriever.setDataSource(videoPath)
        for (i in 0 until PREVIEW_FRAME_COUNT) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val timeUs = (startMs + windowMs * i / PREVIEW_FRAME_COUNT) * 1000L
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                PREVIEW_MAX_PX,
                PREVIEW_MAX_PX,
            )?.let { frames.add(it) }
        }
        return frames
    } catch (e: kotlinx.coroutines.CancellationException) {
        frames.forEach { it.recycle() } // освободить частично декодированные кадры
        throw e
    } catch (e: RuntimeException) {
        frames.forEach { it.recycle() }
        return emptyList()
    } finally {
        retriever.release()
    }
}
