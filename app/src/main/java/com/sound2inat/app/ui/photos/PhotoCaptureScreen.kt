package com.sound2inat.app.ui.photos

import android.view.ScaleGestureDetector
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.ZoomState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sound2inat.app.R
import com.sound2inat.app.permissions.LocalPermissionsController
import com.sound2inat.app.ui.theme.cornerLarge24
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.math.abs

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun PhotoCaptureScreen(
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
    onRecordGif: (videoPath: String, draftId: String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val permissions = LocalPermissionsController.current
    val vm: PhotoCaptureViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showDiscardDialog by remember { mutableStateOf(false) }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var minZoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var flashTrigger by remember { mutableIntStateOf(0) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var captureMode by remember { mutableStateOf(CaptureMode.Photo) }
    val recorder = remember {
        Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD))
            .build()
    }
    val videoCapture = remember { VideoCapture.withOutput(recorder) }
    var videoRecorder by remember { mutableStateOf<VideoRecorder?>(null) }
    var recordingMs by remember { mutableLongStateOf(0L) }
    var isRecording by remember { mutableStateOf(false) }
    var videoBound by remember { mutableStateOf(false) }
    var recordRequested by remember { mutableStateOf(false) }

    val zoomGestureDetector = remember(context) {
        ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val boundCamera = camera ?: return false
                    val nextZoom = (zoomRatio * detector.scaleFactor).coerceIn(minZoom, maxZoom)
                    boundCamera.cameraControl.setZoomRatio(nextZoom)
                    return true
                }
            },
        )
    }

    LaunchedEffect(permissions) {
        vm.initWithPermissions(permissions)
    }

    DisposableEffect(state.canBindCamera, captureMode, lifecycleOwner) {
        if (!state.canBindCamera) {
            onDispose { }
        } else {
            val providerFuture = ProcessCameraProvider.getInstance(context)
            providerFuture.addListener(
                {
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    runCatching {
                        provider.unbindAll()
                        videoBound = false
                        if (captureMode == CaptureMode.Photo) {
                            val capture = ImageCapture.Builder()
                                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                                .build()
                            val boundCamera = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                capture,
                            )
                            cameraProvider = provider
                            imageCapture = capture
                            camera = boundCamera
                        } else {
                            val boundCamera = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                videoCapture,
                            )
                            cameraProvider = provider
                            imageCapture = null
                            camera = boundCamera
                            videoBound = true
                        }
                    }.onFailure {
                        imageCapture = null
                        camera = null
                        videoBound = false
                    }
                },
                mainExecutor,
            )
            onDispose {
                // NOTE: this effect is keyed on captureMode, so it re-runs on every Photo<->Video
                // switch. Do NOT touch recording state here — a long press sets captureMode=Video
                // and recordRequested=true, and resetting recordRequested here would cancel the
                // pending recording before it starts. Recording teardown on screen-leave is handled
                // by the separate Unit-keyed effect below.
                cameraProvider?.unbindAll()
                imageCapture = null
                camera = null
                videoBound = false
            }
        }
    }

    // Stop an in-flight recording only when the whole screen leaves composition (not on the
    // Photo<->Video rebind above). Keyed on Unit so a mode switch never triggers it.
    DisposableEffect(Unit) {
        onDispose { videoRecorder?.stop() }
    }

    DisposableEffect(camera, lifecycleOwner) {
        val zoomLiveData = camera?.cameraInfo?.zoomState
        if (zoomLiveData == null) {
            onDispose { }
        } else {
            val observer = Observer<ZoomState> { state ->
                zoomRatio = state.zoomRatio
                minZoom = state.minZoomRatio
                maxZoom = state.maxZoomRatio
            }
            zoomLiveData.observe(lifecycleOwner, observer)
            onDispose { zoomLiveData.removeObserver(observer) }
        }
    }

    DisposableEffect(camera, lifecycleOwner) {
        val info = camera?.cameraInfo
        if (info == null) {
            hasFlashUnit = false
            onDispose { }
        } else {
            hasFlashUnit = info.hasFlashUnit()
            val torchLiveData = info.torchState
            val observer = Observer<Int> { value ->
                torchOn = value == TorchState.ON
            }
            torchLiveData.observe(lifecycleOwner, observer)
            onDispose { torchLiveData.removeObserver(observer) }
        }
    }

    DisposableEffect(previewView, zoomGestureDetector) {
        previewView.setOnTouchListener { _, event ->
            zoomGestureDetector.onTouchEvent(event)
        }
        onDispose {
            previewView.setOnTouchListener(null)
        }
    }

    fun setZoom(target: Float) {
        val boundCamera = camera ?: return
        val bounded = target.coerceIn(minZoom, maxZoom)
        boundCamera.cameraControl.setZoomRatio(bounded)
    }

    val defaultErrorStr = stringResource(R.string.photos_capture_default_error)
    val gifRecordErrorStr = stringResource(R.string.gif_record_error)

    fun takePhoto() {
        flashTrigger++
        val capture = imageCapture ?: return
        val prepared = vm.prepareOutputFile()
        val options = ImageCapture.OutputFileOptions.Builder(prepared.file).build()
        capture.takePicture(
            options,
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    scope.launch {
                        vm.onPhotoSaved(
                            photoId = prepared.photoId,
                            file = prepared.file,
                            width = null,
                            height = null,
                        )
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    vm.onPhotoCaptureFailed(
                        photoId = prepared.photoId,
                        file = prepared.file,
                        message = exception.message ?: defaultErrorStr,
                    )
                }
            },
        )
    }

    fun startRecording() {
        if (isRecording) return
        if (!videoBound) return
        val draftId = state.draftId ?: return
        val temp = context.cacheDir.resolve("gif-${UUID.randomUUID()}.mp4")
        val vr = VideoRecorder(context, videoCapture)
        videoRecorder = vr
        isRecording = true
        recordingMs = 0L
        vr.start(
            target = temp,
            onElapsed = { ms -> recordingMs = ms },
            onFinalized = { ok ->
                isRecording = false
                videoRecorder = null
                captureMode = CaptureMode.Photo
                if (ok) {
                    onRecordGif(temp.absolutePath, draftId)
                } else {
                    // onPhotoCaptureFailed calls file.delete() internally
                    vm.onPhotoCaptureFailed(
                        photoId = "",
                        file = temp,
                        message = gifRecordErrorStr,
                    )
                }
            },
        )
    }

    fun stopRecording() {
        videoRecorder?.stop()
    }

    LaunchedEffect(Unit) {
        snapshotFlow { recordRequested && videoBound && !isRecording }
            .collect { ready -> if (ready) startRecording() }
    }

    val importErrorStr = stringResource(R.string.photos_capture_import_error)
    val openGallery = rememberGalleryPicker { uris ->
        scope.launch { vm.onImagesImported(uris, importErrorStr) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            state.canBindCamera -> {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )

                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 8.dp),
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (isRecording) {
                            Text(
                                text = "${recordingMs / 1000}.${(recordingMs % 1000) / 100}s / ${MAX_GIF_RECORD_MS / 1000}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (state.photoCount > 0) {
                                CameraHudPill(
                                    icon = Icons.Outlined.PhotoLibrary,
                                    text = state.photoCount.toString(),
                                    contentDescription = pluralStringResource(
                                        R.plurals.photos_capture_count,
                                        state.photoCount,
                                        state.photoCount
                                    ),
                                )
                            }
                            ZoomChip("1x", selected = isZoomSelected(zoomRatio, 1f), onClick = { setZoom(1f) })
                            if (maxZoom >= 2f) {
                                ZoomChip("2x", selected = isZoomSelected(zoomRatio, 2f), onClick = { setZoom(2f) })
                            }
                            if (maxZoom >= 4f) {
                                ZoomChip("4x", selected = isZoomSelected(zoomRatio, 4f), onClick = { setZoom(4f) })
                            }
                            if (hasFlashUnit) {
                                FilledTonalIconButton(
                                    onClick = { camera?.cameraControl?.enableTorch(!torchOn) },
                                    modifier = Modifier.size(40.dp),
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = if (torchOn) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                    ),
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = if (torchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                                        contentDescription = stringResource(
                                            if (torchOn) {
                                                R.string.photos_capture_torch_off
                                            } else {
                                                R.string.photos_capture_torch_on
                                            },
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isRecording) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 96.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                    ) {
                        Text(
                            text = stringResource(R.string.gif_capture_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(16.dp),
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.74f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = openGallery,
                            modifier = Modifier.size(48.dp),
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Outlined.PhotoLibrary,
                                contentDescription = stringResource(R.string.photos_capture_from_gallery),
                            )
                        }
                        IconButton(
                            onClick = {
                                when {
                                    state.isExistingDraft -> onCancel()
                                    state.photoCount == 0 -> {
                                        scope.launch {
                                            vm.discardIfEmpty()
                                            onCancel()
                                        }
                                    }
                                    else -> showDiscardDialog = true
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.photos_capture_cancel),
                            )
                        }
                        val shutterEnabled = imageCapture != null || videoBound
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(72.dp),
                        ) {
                            // Shutter must NOT be a clickable button: FilledTonalIconButton's
                            // built-in clickable consumes the tap's "up" event, which cancels the
                            // pointerInput gesture below (waitForUpOrCancellation returns null) so
                            // takePhoto() never fires. A plain Box has no competing pointer handler.
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (shutterEnabled) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                        },
                                    )
                                    .pointerInput(shutterEnabled) {
                                        if (!shutterEnabled) return@pointerInput
                                        awaitEachGesture {
                                            awaitFirstDown()
                                            var longPress = false
                                            val up = try {
                                                withTimeout(LONG_PRESS_THRESHOLD_MS) {
                                                    waitForUpOrCancellation()
                                                }
                                            } catch (_: PointerEventTimeoutCancellationException) {
                                                longPress = true
                                                null
                                            }
                                            when {
                                                longPress -> {
                                                    captureMode = CaptureMode.Video
                                                    recordRequested = true
                                                    waitForUpOrCancellation()
                                                    recordRequested = false
                                                    stopRecording()
                                                    if (videoRecorder == null) captureMode = CaptureMode.Photo
                                                }
                                                up != null -> takePhoto()
                                                // else: gesture cancelled -> no-op
                                            }
                                        }
                                    },
                            ) {
                                androidx.compose.material3.Icon(
                                    imageVector = Icons.Filled.CameraAlt,
                                    contentDescription = stringResource(
                                        if (isRecording) {
                                            R.string.gif_recording_cd
                                        } else {
                                            R.string.photos_capture_shutter
                                        },
                                    ),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                            if (isRecording) {
                                CircularProgressIndicator(
                                    progress = { recordingMs / MAX_GIF_RECORD_MS.toFloat() },
                                    modifier = Modifier.size(72.dp),
                                    strokeWidth = 3.dp,
                                )
                            }
                        }
                        IconButton(
                            enabled = state.doneEnabled && state.draftId != null,
                            modifier = Modifier.size(48.dp),
                            onClick = { state.draftId?.let(onDone) },
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = stringResource(R.string.photos_capture_done),
                            )
                        }
                    }
                }
            }

            state.showCameraPermissionDenied -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Card(
                        shape = cornerLarge24,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(stringResource(R.string.photos_capture_permission_required))
                            Button(onClick = { vm.openAppSettings(permissions) }) {
                                Text(stringResource(R.string.photos_capture_open_settings))
                            }
                        }
                    }
                }
            }

            else -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.photos_capture_checking_permission))
                }
            }
        }
        LastShotThumbnail(
            path = state.lastThumbnailPath,
            contentDescription = stringResource(R.string.photos_capture_last_photo),
            onClick = { state.draftId?.let(onDone) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = 96.dp),
        )
        CaptureFlashOverlay(trigger = flashTrigger)
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.photos_capture_discard_title)) },
            text = {
                Text(
                    androidx.compose.ui.res.pluralStringResource(
                        R.plurals.photos_capture_discard_body,
                        state.photoCount,
                        state.photoCount,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.photos_capture_discard_keep))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch {
                        vm.discardDraft()
                        showDiscardDialog = false
                        onCancel()
                    }
                }) {
                    Text(stringResource(R.string.photos_capture_discard_confirm))
                }
            },
        )
    }
}

@Composable
private fun ZoomChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        shape = RoundedCornerShape(999.dp),
        border = null,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    )
}

@Composable
private fun CameraHudPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    contentDescription: String,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(
                imageVector = icon,
                contentDescription = contentDescription,
            )
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private fun isZoomSelected(current: Float, target: Float): Boolean = abs(current - target) < 0.15f
