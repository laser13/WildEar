package com.sound2inat.app.nav

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.sound2inat.app.ui.home.HomeScreen
import com.sound2inat.app.ui.photos.GifEditorScreen
import com.sound2inat.app.ui.photos.PhotoCaptureScreen
import com.sound2inat.app.ui.photos.PhotoReviewScreen
import com.sound2inat.app.ui.photos.PhotosScreen
import com.sound2inat.app.ui.radar.RadarScreen
import com.sound2inat.app.ui.recording.RecordingScreen
import com.sound2inat.app.ui.review.ReviewScreen
import com.sound2inat.app.ui.settings.SettingsScreen

@Suppress("FunctionNaming")
@Composable
internal fun Sound2iNatNavHost(
    nav: NavHostController,
    tabs: MainTabsState,
    isOnTabs: Boolean,
    padding: PaddingValues,
) {
    // The tabs run under the system navigation bar; every other screen stops above it.
    val hostPadding = PaddingValues(
        top = padding.calculateTopPadding(),
        bottom = if (isOnTabs) 0.dp else padding.calculateBottomPadding(),
    )
    NavHost(
        navController = nav,
        startDestination = Routes.HOME,
        modifier = Modifier
            .padding(hostPadding)
            .consumeWindowInsets(hostPadding),
    ) {
        composable(Routes.HOME) {
            TabPager(tabs) { tab, isOpen, bottomPadding ->
                when (tab) {
                    MainTab.RECORDINGS -> HomeScreen(
                        bottomPadding = bottomPadding,
                        onOpenDraft = { id -> nav.navigate(Routes.review(id)) },
                        onSettings = { nav.navigate(Routes.SETTINGS) },
                    )
                    MainTab.PHOTOS -> PhotosScreen(
                        bottomPadding = bottomPadding,
                        onOpenPhotoDraft = { id -> nav.navigate(Routes.photoReview(id)) },
                        onStartCapture = { nav.navigate(Routes.photoCapture()) },
                    )
                    MainTab.NEARBY -> RadarScreen(
                        isOpen = isOpen,
                        bottomPadding = bottomPadding,
                        onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    )
                }
            }
        }
        composable(Routes.RECORDING) {
            RecordingScreen(
                onDone = { id ->
                    tabs.openUnseen(MainTab.RECORDINGS)
                    nav.navigate(Routes.review(id)) { popUpTo(Routes.HOME) }
                },
                onCancel = { nav.popBackStack() },
            )
        }
        composable(
            route = Routes.REVIEW,
            arguments = listOf(navArgument("draftId") { type = NavType.StringType }),
        ) {
            ReviewScreen(onBack = { nav.popBackStack() })
        }
        composable(
            route = Routes.PHOTO_CAPTURE,
            arguments = listOf(
                navArgument("draftId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) {
            PhotoCaptureScreen(
                onDone = { id ->
                    nav.navigate(Routes.photoReview(id)) {
                        val policy = NavigationPolicies.PHOTO_CAPTURE_DONE
                        popUpTo(policy.popUpToRoute) { inclusive = policy.inclusive }
                        launchSingleTop = policy.launchSingleTop
                    }
                },
                onCancel = { nav.popBackStack() },
                onRecordGif = { videoPath, draftId ->
                    nav.navigate(Routes.gifEditor(videoPath, draftId))
                },
            )
        }
        composable(
            route = Routes.GIF_EDITOR,
            arguments = listOf(
                navArgument("videoPath") { type = NavType.StringType },
                navArgument("draftId") { type = NavType.StringType },
            ),
        ) {
            GifEditorScreen(
                onDone = { draftId ->
                    nav.navigate(
                        Routes.photoReview(draftId)
                    ) { popUpTo(Routes.GIF_EDITOR) { inclusive = true } }
                },
                onBack = { nav.popBackStack() },
            )
        }
        composable(
            route = Routes.PHOTO_REVIEW,
            arguments = listOf(navArgument("photoDraftId") { type = NavType.StringType }),
        ) {
            PhotoReviewScreen(
                onBack = { nav.popBackStack() },
                onAddMorePhotos = { id -> nav.navigate(Routes.photoCapture(id)) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { nav.popBackStack() })
        }
    }
}
