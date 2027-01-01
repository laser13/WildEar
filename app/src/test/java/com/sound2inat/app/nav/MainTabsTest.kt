package com.sound2inat.app.nav

import android.app.Application
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.common.truth.Truth.assertThat
import com.sound2inat.app.ui.radar.RadarMap
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w393dp-h873dp-440dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainTabsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var tabs: MainTabsState
    private lateinit var view: View
    private var bottomPadding = 0.dp
    private lateinit var back: OnBackPressedDispatcher
    private var isShown by mutableStateOf(true)
    private val photoRow = LazyListState()
    private val opened = mutableListOf<MainTab>()

    @Before
    fun setUp() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            tabs = rememberMainTabsState()
            view = LocalView.current
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            if (!isShown) return@setContent
            TabPager(tabs) { tab, isOpen, padding ->
                bottomPadding = padding
                if (isOpen && tab !in opened) opened += tab
                Column(Modifier.fillMaxSize().testTag("page-$tab")) {
                    when (tab) {
                        MainTab.RECORDINGS -> LazyRow(Modifier.testTag("photos"), photoRow) {
                            items(20) { Box(Modifier.size(100.dp)) { Text("bird $it") } }
                        }
                        MainTab.PHOTOS -> Unit
                        MainTab.NEARBY -> RadarMap(
                            pins = emptyList(),
                            userLocation = null,
                            onPinTap = {},
                            modifier = Modifier.fillMaxWidth().height(280.dp).testTag("map"),
                        )
                    }
                }
            }
        }
        advance(300)
    }

    @Test
    fun `the open tab shows its name at launch, then hides it`() {
        compose.onNodeWithText("Recordings").assertIsDisplayed()

        advance(2_000)

        compose.onNodeWithText("Recordings").assertDoesNotExist()
    }

    @Test
    fun `a swipe opens the next tab and shows its name for a moment`() {
        advance(2_000)

        compose.onNodeWithTag("page-RECORDINGS").performTouchInput { swipeLeft() }
        advance(700)

        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.PHOTOS.ordinal)
        compose.onNodeWithText("Photos").assertIsDisplayed()
        compose.onNodeWithText("Recordings").assertDoesNotExist()

        advance(2_000)
        compose.onNodeWithText("Photos").assertDoesNotExist()
    }

    @Test
    fun `tapping the strip offers all tabs`() {
        advance(2_000)

        compose.onNodeWithContentDescription("Tabs").performClick()
        advance(500)
        compose.onNodeWithText("Recordings").assertIsDisplayed()
        compose.onNodeWithText("Photos").assertIsDisplayed()
        compose.onNodeWithText("Nearby").performClick()
        advance(1_000)

        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.NEARBY.ordinal)
        assertThat(tabs.isMenuOpen).isFalse()
    }

    @Test
    fun `a tap just above the strip counts as a tap on it`() {
        advance(2_000)

        compose.onNodeWithTag("page-RECORDINGS").performTouchInput {
            down(bottomCenter.copy(y = bottom - 15.dp.toPx()))
            up()
        }
        advance(500)

        assertThat(tabs.isMenuOpen).isTrue()
    }

    @Test
    fun `offered tabs hide when nothing is chosen`() {
        compose.onNodeWithContentDescription("Tabs").performClick()
        advance(6_000)

        assertThat(tabs.isMenuOpen).isFalse()
        compose.onNodeWithText("Nearby").assertDoesNotExist()
    }

    @Test
    fun `dragging along the strip switches tabs`() {
        compose.onNodeWithContentDescription("Tabs").performTouchInput { swipeLeft() }
        advance(1_000)

        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.PHOTOS.ordinal)
    }

    @Test
    fun `a tab only dragged into view is not open`() {
        goTo(MainTab.PHOTOS)

        compose.onNodeWithTag("page-PHOTOS").performTouchInput {
            down(centerRight)
            repeat(10) { moveBy(Offset(-width / 40f, 0f)) }
        }
        advance(100)

        compose.onNodeWithTag("page-NEARBY").assertExists()
        assertThat(opened).doesNotContain(MainTab.NEARBY)
    }

    @Test
    fun `a sideways drag on the map moves the map, not the tabs`() {
        goTo(MainTab.NEARBY)

        compose.onNodeWithTag("map").performTouchInput { swipe(centerLeft, centerRight, 200) }
        advance(1_000)

        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.NEARBY.ordinal)
    }

    @Test
    fun `a photo row scrolls to its end before the tabs move`() {
        compose.onNodeWithTag("photos").performTouchInput { swipeLeft() }
        advance(1_500)
        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.RECORDINGS.ordinal)

        compose.runOnIdle { photoRow.requestScrollToItem(19) }
        advance(100)
        compose.onNodeWithTag("photos").performTouchInput { swipeLeft() }
        advance(1_500)
        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.PHOTOS.ordinal)
    }

    @Test
    fun `back closes the offered tabs first, then returns to recordings`() {
        goTo(MainTab.NEARBY)
        compose.onNodeWithContentDescription("Tabs").performClick()
        advance(500)

        compose.runOnIdle { back.onBackPressed() }
        advance(500)
        assertThat(tabs.isMenuOpen).isFalse()
        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.NEARBY.ordinal)

        compose.runOnIdle { back.onBackPressed() }
        advance(1_000)
        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.RECORDINGS.ordinal)
    }

    @Test
    fun `a tab chosen behind another screen is open on return`() {
        goTo(MainTab.PHOTOS)
        compose.runOnIdle { isShown = false }
        advance(500)

        compose.runOnIdle { tabs.openUnseen(MainTab.RECORDINGS) }
        advance(500)
        compose.runOnIdle { isShown = true }
        advance(500)

        compose.onNodeWithTag("page-RECORDINGS").assertIsDisplayed()
        assertThat(tabs.pager.settledPage).isEqualTo(MainTab.RECORDINGS.ordinal)
    }

    @Test
    fun `pages run under the strip and the system buttons`() {
        showSystemButtons()

        val page = compose.onNodeWithTag("page-RECORDINGS").fetchSemanticsNode().boundsInRoot
        val strip = compose.onNodeWithContentDescription("Tabs").fetchSemanticsNode().boundsInRoot

        assertThat(page.bottom).isEqualTo(view.height.toFloat())
        assertThat(strip.bottom).isEqualTo(view.height - SYSTEM_BUTTONS_PX.toFloat())
    }

    @Test
    fun `the end of a page is kept clear of the system buttons`() {
        val without = bottomPadding
        showSystemButtons()

        assertThat((bottomPadding - without).value).isWithin(0.1f).of(48f)
    }

    @Test
    fun `capture buttons move out of the way of a label under them`() {
        assertThat(tabs.hinted).isEqualTo(MainTab.RECORDINGS)
        assertThat(tabs.buttonLift).isEqualTo(0.dp)

        for (tab in listOf(MainTab.PHOTOS, MainTab.NEARBY)) {
            compose.runOnIdle { tabs.openUnseen(tab) }
            advance(300)
            assertThat(tabs.hinted).isEqualTo(tab)
            assertThat(tabs.buttonLift).isGreaterThan(0.dp)
        }

        advance(2_000)
        assertThat(tabs.buttonLift).isEqualTo(0.dp)
    }

    private fun showSystemButtons() {
        compose.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, SYSTEM_BUTTONS_PX))
                .build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        advance(500)
    }

    private fun goTo(tab: MainTab) {
        compose.runOnIdle { tabs.openUnseen(tab) }
        advance(2_000)
    }

    /** The extra frame lets a tap reach the composition before the time jump starts its animations. */
    private fun advance(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private companion object {
        /** 48 dp at the test's density. */
        const val SYSTEM_BUTTONS_PX = 132
    }
}
