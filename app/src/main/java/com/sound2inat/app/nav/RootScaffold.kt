package com.sound2inat.app.nav

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
                Row(
                    modifier = Modifier.offset { IntOffset(0, -buttonLift.roundToPx()) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SmallFloatingActionButton(
                        onClick = { nav.navigate(Routes.RECORDING) },
                        containerColor = recordButton,
                        contentColor = onRecordButton,
                    ) {
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = stringResource(R.string.cd_fab_record_audio),
                        )
                    }
                    SmallFloatingActionButton(onClick = { nav.navigate(Routes.photoCapture()) }) {
                        Icon(
                            Icons.Outlined.CameraAlt,
                            contentDescription = stringResource(R.string.cd_fab_take_photos),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Sound2iNatNavHost(nav = nav, tabs = tabs, isOnTabs = isOnTabs, padding = padding)
    }
}
