package com.sound2inat.app.ui.photos

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

const val MAX_GALLERY_ITEMS = 10

/**
 * Returns a lambda that opens the system photo picker (no runtime permission needed).
 * [onPicked] is invoked with the chosen image uris; it is NOT called when the user
 * cancels (empty result).
 */
@Composable
fun rememberGalleryPicker(
    maxItems: Int = MAX_GALLERY_ITEMS,
    onPicked: (List<Uri>) -> Unit,
): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        PickMultipleVisualMedia(maxItems),
    ) { uris ->
        if (uris.isNotEmpty()) onPicked(uris)
    }
    val request = remember {
        PickVisualMediaRequest(PickVisualMedia.ImageOnly)
    }
    return remember(launcher, request) { { launcher.launch(request) } }
}
