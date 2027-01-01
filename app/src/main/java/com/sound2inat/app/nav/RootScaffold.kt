package com.sound2inat.app.nav

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sound2inat.app.R
import com.sound2inat.app.ui.theme.onRecordButton
import com.sound2inat.app.ui.theme.recordButton

/**
 * Top-level scaffold owning the capture shortcuts, which show only over the tabs.
 */
@Suppress("FunctionNaming")
@Composable
fun RootScaffold() {
    val nav = rememberNavController()
    val tabs = rememberMainTabsState()
    val backStack by nav.currentBackStackEntryAsState()
    val isOnTabs = backStack?.destination?.route == Routes.HOME
    val buttonLift by animateDpAsState(tabs.buttonLift, label = "captureButtons")

    Scaffold(
        floatingActionButton = {
            if (isOnTabs) {
                CaptureButtons(
                    onRecord = { nav.navigate(Routes.RECORDING) },
                    onTakePhotos = { nav.navigate(Routes.photoCapture()) },
                    modifier = Modifier.offset { IntOffset(0, -buttonLift.roundToPx()) },
                )
            }
        },
    ) { padding ->
        Sound2iNatNavHost(nav = nav, tabs = tabs, isOnTabs = isOnTabs, padding = padding)
    }
}

/** Recording is the main action: its button is larger and sits where the thumb rests, away from the edge. */
@Composable
private fun CaptureButtons(onRecord: () -> Unit, onTakePhotos: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FloatingActionButton(
            onClick = onRecord,
            modifier = Modifier.size(RECORD_BUTTON_SIZE),
            shape = RoundedCornerShape(BUTTON_CORNER_PERCENT),
            containerColor = recordButton,
            contentColor = onRecordButton,
        ) {
            Icon(
                Icons.Outlined.Mic,
                contentDescription = stringResource(R.string.cd_fab_record_audio),
                modifier = Modifier.size(38.dp),
            )
        }
        FloatingActionButton(
            onClick = onTakePhotos,
            modifier = Modifier.size(56.dp),
            shape = RoundedCornerShape(BUTTON_CORNER_PERCENT),
        ) {
            Icon(
                Icons.Outlined.CameraAlt,
                contentDescription = stringResource(R.string.cd_fab_take_photos),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

internal val RECORD_BUTTON_SIZE = 76.dp
private const val BUTTON_CORNER_PERCENT = 36
