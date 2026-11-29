package com.sound2inat.app.ui.review

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.sound2inat.app.ui.photos.rememberGalleryPicker
import java.util.UUID

/** Habitat-photo entry points, hoisted so the top bar can offer them. */
class HabitatPhotoActions(val takePhoto: () -> Unit, val pickFromGallery: () -> Unit)

/**
 * Owns the camera and gallery launchers for [draftId]. The pending photo id/path survive the
 * camera round-trip in saved state, so a recreated activity still files the photo under the draft.
 */
@Composable
fun rememberHabitatPhotoActions(draftId: String, vm: ReviewViewModel): HabitatPhotoActions {
    val context = LocalContext.current
    var pendingPhotoId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPhotoPath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val id = pendingPhotoId
        val path = pendingPhotoPath
        if (success && id != null && path != null) vm.onPhotoTaken(draftId, id, path)
        pendingPhotoId = null
        pendingPhotoPath = null
    }
    val openGallery = rememberGalleryPicker { uris -> vm.onGalleryPicked(draftId, uris) }
    return remember(draftId, camera, openGallery) {
        HabitatPhotoActions(
            takePhoto = {
                val newId = UUID.randomUUID().toString()
                val (uri, path) = vm.preparePhotoCaptureWithPath(context, draftId, newId)
                pendingPhotoId = newId
                pendingPhotoPath = path
                camera.launch(uri)
            },
            pickFromGallery = { openGallery() },
        )
    }
}
