package com.viktorolsson.spotter.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.viktorolsson.spotter.feature.history.HistoryRoute
import com.viktorolsson.spotter.feature.plan.PlanRoute
import com.viktorolsson.spotter.feature.session.SessionRoute
import com.viktorolsson.spotter.feature.today.TodayRoute
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Switching bottom tabs must never show both: during a crossfade the old one shows behind the
 * new one, and a quick second tap lands mid-transition (the iOS report). Pages glide in and a
 * workout slides up over the tab. The clock is driven by hand.
 * With the old 700 ms fade the previous tab stayed for about 47 frames; without it Navigation
 * still takes a few frames to drop the old entry, so each check is 100 ms after the tap.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransitionsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController

    private fun showApp() {
        compose.setContent {
            nav = rememberNavController()
            val tabFrame = remember { TabFrame() }
            SpotterNavHost(nav) {
                composable<TodayRoute> {
                    tabFrame.Content(TopLevelDestination.TODAY) { Text("Today tab", Modifier.fillMaxSize().background(Color.Red)) }
                }
                composable<HistoryRoute> { tabFrame.Content(TopLevelDestination.HISTORY) { Text("History tab", Modifier.fillMaxSize()) } }
                composable<PlanRoute> { Text("Plan screen") }
                composable<SessionRoute> { Text("Workout screen") }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun advanceAMoment() = compose.mainClock.advanceTimeBy(100)

    @Test
    fun switchingTabsShowsOnlyTheNewTabAMomentLater() {
        showApp()
        compose.runOnUiThread { nav.navigateToTab(TopLevelDestination.HISTORY) }
        advanceAMoment()

        compose.onNodeWithText("History tab").assertExists()
        compose.onNodeWithText("Today tab").assertDoesNotExist()
    }

    @Test
    fun switchingBackAndForthQuicklyEndsOnTheLastTabAlone() {
        showApp()
        compose.runOnUiThread { nav.navigateToTab(TopLevelDestination.HISTORY) }
        // Back again while the old fade would still be running.
        compose.mainClock.advanceTimeBy(300)
        compose.runOnUiThread { nav.navigateToTab(TopLevelDestination.TODAY) }
        advanceAMoment()

        compose.onNodeWithText("Today tab").assertExists()
        compose.onNodeWithText("History tab").assertDoesNotExist()
    }

    @Test
    fun theOldTabNeverShowsThroughTheNewOneFadingIn() {
        showApp()
        compose.runOnUiThread { nav.navigateToTab(TopLevelDestination.HISTORY) }
        repeat(FADE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            if (compose.onAllNodesWithText("History tab").fetchSemanticsNodes().isNotEmpty()) {
                val screen = compose.onRoot().captureToImage().toPixelMap()
                val middle = screen[screen.width / 2, screen.height / 2]
                assertTrue(middle.red <= middle.green + 0.1f, "The red Today tab shows in frame $it")
            }
        }
    }

    @Test
    fun openingAPageShowsBothMidMoveThenThePageAlone() {
        showApp()
        compose.runOnUiThread { nav.navigate(PlanRoute) }
        compose.mainClock.advanceTimeBy(60)

        compose.onNodeWithText("Plan screen").assertExists()
        compose.onNodeWithText("Today tab").assertExists()

        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Plan screen").assertExists()
        compose.onNodeWithText("Today tab").assertDoesNotExist()
    }

    @Test
    fun aWorkoutSlidesOverTheTabWhichStaysInPlace() {
        showApp()
        val tabTop = compose.onNodeWithText("Today tab").getUnclippedBoundsInRoot().top
        compose.runOnUiThread { nav.navigate(SessionRoute(1)) }
        compose.mainClock.advanceTimeBy(150)

        assertEquals(tabTop, compose.onNodeWithText("Today tab").getUnclippedBoundsInRoot().top)
        assertTrue(compose.onNodeWithText("Workout screen").getUnclippedBoundsInRoot().top > tabTop)

        compose.mainClock.advanceTimeBy(500)
        assertEquals(tabTop, compose.onNodeWithText("Workout screen").getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("Today tab").assertDoesNotExist()
    }

    @Test
    fun closingAWorkoutSlidesItDownOffTheTab() {
        showApp()
        compose.runOnUiThread { nav.navigate(SessionRoute(1)) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnUiThread { nav.popBackStack() }
        compose.mainClock.advanceTimeBy(150)

        val tabTop = compose.onNodeWithText("Today tab").getUnclippedBoundsInRoot().top
        assertTrue(compose.onNodeWithText("Workout screen").getUnclippedBoundsInRoot().top > tabTop)

        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Workout screen").assertDoesNotExist()
    }

    @Test
    fun closingAPageTwiceQuicklyEndsOnTheTab() {
        showApp()
        compose.runOnUiThread { nav.navigate(PlanRoute) }
        compose.mainClock.advanceTimeBy(1_000)
        // What every "back" button does (SpotterApp): it only ever closes its own screen.
        compose.runOnUiThread { nav.popBackStack<PlanRoute>(inclusive = true) }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnUiThread { nav.popBackStack<PlanRoute>(inclusive = true) }
        compose.mainClock.advanceTimeBy(500)

        compose.onNodeWithText("Today tab").assertExists()
        compose.onNodeWithText("Plan screen").assertDoesNotExist()
    }

    private companion object {
        /** Longer than the tab's fade. */
        const val FADE_FRAMES = 15
    }
}
