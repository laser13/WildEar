package com.sound2inat.app.ui.review

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sound2inat.app.R

/** Camera and gallery icons plus a «⋮» menu holding the less frequent recording actions. */
@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun ReviewTopBarActions(
    photoActions: HabitatPhotoActions,
    exporting: ExportingAction?,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onSpectrogramSettings: () -> Unit,
    onDelete: () -> Unit,
) {
    IconButton(onClick = photoActions.takePhoto) {
        Icon(Icons.Outlined.AddAPhoto, contentDescription = stringResource(R.string.cd_take_habitat_photo))
    }
    IconButton(onClick = photoActions.pickFromGallery) {
        Icon(Icons.Outlined.PhotoLibrary, contentDescription = stringResource(R.string.cd_pick_habitat_photo_gallery))
    }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { menuOpen = true }) {
        // Share/Save recording live in the menu, so the export spinner replaces the «⋮» icon.
        if (exporting is ExportingAction.FullRecordingShare || exporting is ExportingAction.FullRecordingSave) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.cd_more))
        }
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        val idle = exporting == null
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_share_recording)) },
            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
            enabled = idle,
            onClick = {
                menuOpen = false
                onShare()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_save_recording)) },
            leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
            enabled = idle,
            onClick = {
                menuOpen = false
                onSave()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_spectrogram_settings)) },
            leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
            onClick = {
                menuOpen = false
                onSpectrogramSettings()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_delete_recording), color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            onClick = {
                menuOpen = false
                onDelete()
            },
        )
    }
}
