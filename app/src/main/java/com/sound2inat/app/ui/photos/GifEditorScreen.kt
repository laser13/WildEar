package com.sound2inat.app.ui.photos

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sound2inat.app.R
import com.sound2inat.gif.GifEncoder
import com.sound2inat.gif.RetrieverFrameSource
import com.sound2inat.storage.PhotoDraftRepository
import com.sound2inat.storage.PhotoObservationFileStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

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
}

// ──────────────────────────────────────────────────────────────────────────────
// Screen composable
// ──────────────────────────────────────────────────────────────────────────────

private const val THUMBNAIL_COUNT = 8
private const val THUMBNAIL_SIZE_PX = 96

@Suppress("FunctionNaming")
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
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val editorVm = vm
    if (editorVm == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return@GifEditorScreen
    }

    val state by editorVm.state.collectAsStateWithLifecycle()

    // ── Navigation side-effects ──────────────────────────────────────────────
    LaunchedEffect(state.doneGifPath) {
        if (state.doneGifPath != null) {
            onDone(hostVm.draftId)
        }
    }
    val errorTooLarge = stringResource(R.string.gif_error_too_large)
    val errorEncode = stringResource(R.string.gif_error_encode)
    LaunchedEffect(state.error) {
        val err = state.error ?: return@LaunchedEffect
        val msg = if (err == GifEditorError.TOO_LARGE) errorTooLarge else errorEncode
        snackbarHostState.showSnackbar(msg)
    }

    // ── Thumbnail strip (8 small frames, loaded once per video) ─────────────
    var thumbnails by remember(hostVm.videoPath) { mutableStateOf<List<Bitmap>>(emptyList()) }
    DisposableEffect(hostVm.videoPath) {
        val retriever = MediaMetadataRetriever()
        var disposed = false
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    retriever.setDataSource(hostVm.videoPath)
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 1L
                    val frames = (0 until THUMBNAIL_COUNT).mapNotNull { i ->
                        val timeUs = (durMs * i / THUMBNAIL_COUNT) * 1000L
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST,
                            THUMBNAIL_SIZE_PX,
                            THUMBNAIL_SIZE_PX,
                        )
                    }
                    if (!disposed) thumbnails = frames
                } finally {
                    retriever.release()
                }
            }
        }
        onDispose { disposed = true }
    }

    // ── Crop state (in composable coords mapped to source frame coords) ──────
    var cropScale by remember { mutableFloatStateOf(1f) }
    var cropOffset by remember { mutableStateOf(Offset.Zero) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.gif_editor_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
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
            // ── Frame preview with square crop overlay ───────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Color.Black)
                    .onSizeChanged { previewSize = it }
                    .pointerInput(previewSize, state.cropLeftPx, state.cropTopPx, state.cropSizePx) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            cropScale = (cropScale * zoom).coerceIn(0.2f, 5f)
                            cropOffset = Offset(
                                x = cropOffset.x + pan.x,
                                y = cropOffset.y + pan.y,
                            )
                            // Map composable offset back to source pixel crop.
                            // The entire preview represents [frameWidthPx x frameHeightPx].
                            if (previewSize.width > 0 && previewSize.height > 0) {
                                val scaleX = state.frameWidthPx.toFloat() / previewSize.width
                                val scaleY = state.frameHeightPx.toFloat() / previewSize.height
                                val newSize = (state.cropSizePx / cropScale).toInt()
                                    .coerceIn(1, min(state.frameWidthPx, state.frameHeightPx).coerceAtLeast(1))
                                val newLeft = (state.cropLeftPx - pan.x * scaleX).toInt()
                                    .coerceIn(0, max(0, state.frameWidthPx - newSize))
                                val newTop = (state.cropTopPx - pan.y * scaleY).toInt()
                                    .coerceIn(0, max(0, state.frameHeightPx - newSize))
                                editorVm.setCrop(newLeft, newTop, newSize)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                // Show a thumbnail in the background
                thumbnails.firstOrNull()?.let { bmp ->
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawImage(bmp.asImageBitmap())
                    }
                }
                // Square crop overlay
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (previewSize.width > 0 && state.cropSizePx > 0) {
                        val displayFrameW = size.width
                        val displayFrameH = size.height
                        val displayCropSize = min(displayFrameW, displayFrameH) * cropScale
                        val centerX = displayFrameW / 2 + cropOffset.x
                        val centerY = displayFrameH / 2 + cropOffset.y
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(centerX - displayCropSize / 2, centerY - displayCropSize / 2),
                            size = androidx.compose.ui.geometry.Size(displayCropSize, displayCropSize),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }
            }

            // ── Timeline slider ──────────────────────────────────────────────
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
                Slider(
                    value = if (maxStart > 0) state.startMs.toFloat() / maxStart.toFloat() else 0f,
                    onValueChange = { fraction ->
                        editorVm.moveWindow((fraction * maxStart).toLong())
                    },
                    enabled = maxStart > 0 && !state.isRendering,
                )
            }

            Spacer(Modifier.weight(1f))

            // ── Thumbnail strip ──────────────────────────────────────────────
            if (thumbnails.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    thumbnails.forEach { bmp ->
                        Canvas(
                            modifier = Modifier
                                .size(THUMBNAIL_SIZE_PX.dp / 2)
                                .border(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            drawImage(bmp.asImageBitmap())
                        }
                    }
                }
            }

            // ── Create GIF button ────────────────────────────────────────────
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
                    onClick = { editorVm.createGif() },
                    enabled = state.canCreate,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.gif_editor_create))
                }
            }
        }
    }
}
