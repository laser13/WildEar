package com.sound2inat.app.nav

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sound2inat.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class MainTab(@StringRes val label: Int, val icon: ImageVector) {
    RECORDINGS(R.string.nav_recordings, Icons.Outlined.Mic),
    PHOTOS(R.string.nav_photos, Icons.Outlined.PhotoLibrary),
    NEARBY(R.string.title_radar, Icons.Outlined.Public),
}

/** Which tab is open and which tab labels stick out above the strip. */
@Stable
internal class MainTabsState(val pager: PagerState, private val lastHinted: MutableIntState) {
    /** Tab whose label is out for a moment after a change. */
    var hinted: MainTab? by mutableStateOf(null)
        private set

    /** All labels are out, ready to be tapped. */
    var isMenuOpen: Boolean by mutableStateOf(false)

    /** How far the capture buttons move up to stay clear of the labels. */
    val buttonLift: Dp
        get() = when {
            isMenuOpen -> MENU_LABEL_HEIGHT
            // The buttons reach over every label but the first.
            hinted == null || hinted == MainTab.entries.first() -> 0.dp
            else -> HINT_LABEL_HEIGHT
        }

    fun labelHeight(tab: MainTab): Dp = when {
        isMenuOpen -> MENU_LABEL_HEIGHT
        hinted == tab -> HINT_LABEL_HEIGHT
        else -> 0.dp
    }

    suspend fun open(tab: MainTab) {
        isMenuOpen = false
        pager.animateScrollToPage(tab.ordinal)
    }

    /** For a change made while another screen covers the tabs. */
    fun openUnseen(tab: MainTab) = pager.requestScrollToPage(tab.ordinal)

    suspend fun showHints() {
        snapshotFlow { pager.targetPage }.collectLatest { page ->
            if (page == lastHinted.intValue) return@collectLatest
            lastHinted.intValue = page
            isMenuOpen = false
            hinted = MainTab.entries[page]
            try {
                snapshotFlow { pager.isScrollInProgress }.first { !it }
                delay(HINT_MS)
            } finally {
                hinted = null
            }
        }
    }
}

@Composable
internal fun rememberMainTabsState(): MainTabsState {
    val pager = rememberPagerState { MainTab.entries.size }
    val lastHinted = rememberSaveable { mutableIntStateOf(-1) }
    return remember(pager, lastHinted) { MainTabsState(pager, lastHinted) }
}

/**
 * Thin marks, one per tab; the highlight follows the finger. The marks alone are too thin for a
 * finger, so the strip also takes touches a little above them.
 */
@Composable
private fun TabStrip(state: MainTabsState, modifier: Modifier = Modifier) {
    val highlight = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outline
    val description = stringResource(R.string.nav_cd_tabs)
    val current = stringResource(MainTab.entries[state.pager.currentPage].label)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(STRIP_TOUCH_HEIGHT)
            .dragsTabs(state.pager)
            .clickable(interactionSource = null, indication = null, role = Role.Button) {
                state.isMenuOpen = !state.isMenuOpen
            }
            .semantics {
                contentDescription = description
                stateDescription = current
            }
            .wrapContentHeight(Alignment.Bottom)
            .padding(start = SIDE_PADDING, end = SIDE_PADDING, bottom = STRIP_PADDING)
            .height(STRIP_HEIGHT)
            .drawBehind {
                val gap = TAB_GAP.toPx()
                val count = MainTab.entries.size
                val mark = Size((size.width - gap * (count - 1)) / count, size.height)
                val corner = CornerRadius(size.height / 2)
                val rtl = layoutDirection == LayoutDirection.Rtl
                fun left(position: Float) = (if (rtl) count - 1 - position else position) * (mark.width + gap)
                repeat(count) { drawRoundRect(track, Offset(left(it.toFloat()), 0f), mark, corner) }
                val position = state.pager.currentPage + state.pager.currentPageOffsetFraction
                drawRoundRect(highlight, Offset(left(position), 0f), mark, corner)
            },
    )
}

/**
 * Tab pages switched by a sideways swipe. They fill the screen to its bottom edge; the strip and
 * the labels rising from it float over them.
 *
 * @param page `isOpen` is false while the page is only being dragged into view; `bottomPadding` is
 *   the height of everything that floats over the page's bottom, capture buttons included.
 */
@Composable
internal fun TabPager(
    state: MainTabsState,
    modifier: Modifier = Modifier,
    page: @Composable (tab: MainTab, isOpen: Boolean, bottomPadding: Dp) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(state) { state.showHints() }
    LaunchedEffect(state.isMenuOpen) {
        if (!state.isMenuOpen) return@LaunchedEffect
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = MENU_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: MENU_MS,
        )
        state.isMenuOpen = false
    }
    BackHandler(enabled = state.isMenuOpen || state.pager.currentPage != 0) {
        if (state.isMenuOpen) state.isMenuOpen = false else scope.launch { state.open(MainTab.entries.first()) }
    }
    val systemBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(modifier.fillMaxSize()) {
        HorizontalPager(state = state.pager, key = { MainTab.entries[it].name }) { index ->
            page(MainTab.entries[index], state.pager.settledPage == index, systemBar + BUTTONS_CLEARANCE)
        }
        val background = MaterialTheme.colorScheme.background
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(systemBar + FADE_HEIGHT)
                .background(Brush.verticalGradient(listOf(Color.Transparent, background.copy(alpha = FADE_ALPHA)))),
        )
        TabStrip(state, Modifier.align(Alignment.BottomCenter).padding(bottom = systemBar))
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = SIDE_PADDING, end = SIDE_PADDING, bottom = systemBar + LABELS_BOTTOM),
            horizontalArrangement = Arrangement.spacedBy(TAB_GAP),
            verticalAlignment = Alignment.Bottom,
        ) {
            MainTab.entries.forEach { tab ->
                TabLabel(
                    tab = tab,
                    selected = tab.ordinal == state.pager.targetPage,
                    targetHeight = state.labelHeight(tab),
                    onClick = {
                        if (state.isMenuOpen) scope.launch { state.open(tab) } else state.isMenuOpen = true
                    },
                )
            }
        }
    }
}

@Composable
private fun RowScope.TabLabel(tab: MainTab, selected: Boolean, targetHeight: Dp, onClick: () -> Unit) {
    val height by animateDpAsState(targetHeight, label = "tabLabel")
    if (height <= 0.dp) {
        Spacer(Modifier.weight(1f))
        return
    }
    val colors = MaterialTheme.colorScheme
    val content = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Box(
        modifier = Modifier
            .weight(1f)
            .height(height)
            .clip(RoundedCornerShape(topStart = LABEL_CORNER, topEnd = LABEL_CORNER))
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainerHigh)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = Modifier
                .requiredHeight(maxOf(height, HINT_LABEL_HEIGHT))
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(tab.icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Text(
                stringResource(tab.label),
                style = MaterialTheme.typography.labelMedium,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Modifier.dragsTabs(pager: PagerState): Modifier = scrollable(
    state = pager,
    orientation = Orientation.Horizontal,
    reverseDirection = ScrollableDefaults.reverseDirection(
        LocalLayoutDirection.current,
        Orientation.Horizontal,
        reverseScrolling = false,
    ),
    flingBehavior = PagerDefaults.flingBehavior(pager),
)

private const val HINT_MS = 1_000L
private const val MENU_MS = 4_000L
private val STRIP_HEIGHT = 3.dp
private val STRIP_PADDING = 3.dp
private val SIDE_PADDING = 16.dp
private val TAB_GAP = 4.dp
private val STRIP_TOUCH_HEIGHT = 32.dp
private val LABELS_BOTTOM = STRIP_PADDING + STRIP_HEIGHT + 2.dp
private val FADE_HEIGHT = 32.dp
private const val FADE_ALPHA = 0.85f

/** The capture buttons with their margins. */
private val BUTTONS_CLEARANCE = RECORD_BUTTON_SIZE + 32.dp
private val HINT_LABEL_HEIGHT = 34.dp
private val MENU_LABEL_HEIGHT = 48.dp
private val LABEL_CORNER = 12.dp
