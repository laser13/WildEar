package com.sound2inat.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.sound2inat.app.data.Settings
import com.sound2inat.app.data.ThemeMode
import com.sound2inat.app.nav.RootScaffold
import com.sound2inat.app.permissions.AndroidPermissionsController
import com.sound2inat.app.permissions.LocalPermissionsController
import com.sound2inat.app.recording.RecordingController
import com.sound2inat.app.ui.theme.Sound2iNatTheme
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settings: Settings

    @Inject lateinit var recordingController: Lazy<RecordingController>

    @Inject lateinit var applicationScope: CoroutineScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The lists run under the system buttons and fade out there on their own.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        // Idempotent and skips the live session, so re-running on Activity recreation is harmless.
        applicationScope.launch { recordingController.get().recoverInterrupted() }
        applicationScope.launch(Dispatchers.IO) { deleteObsoleteFiles(filesDir) }
        val perms = AndroidPermissionsController(this)
        setContent {
            val themeMode by settings.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            Sound2iNatTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalPermissionsController provides perms) {
                        RootScaffold()
                    }
                }
            }
        }
    }
}
