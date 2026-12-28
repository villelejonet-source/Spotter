package com.viktorolsson.spotter.shell

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.unveilIn
import androidx.compose.animation.veilOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import com.viktorolsson.spotter.feature.library.ExercisePickerRoute
import com.viktorolsson.spotter.feature.onboarding.OnboardingRoute
import com.viktorolsson.spotter.feature.session.SessionRoute
import com.viktorolsson.spotter.feature.session.SummaryRoute
import com.viktorolsson.spotter.feature.today.TodayRoute

/**
 * The app's NavHost: every screen's route, starting on Today. A page glides in from the side,
 * a workout and other start-to-finish tasks slide up over what's there ([slidesUp]), and going
 * back plays the same move in reverse. Switching bottom tabs is instant here and the new tab
 * fades itself in ([TabFrame]): NavHost keeps the old screen until its transition ends, so any
 * fade of its own showed the old tab behind the new one and a quick second tap landed in it.
 */
@OptIn(ExperimentalAnimationApi::class) // veilOut and unveilIn
@Composable
internal fun SpotterNavHost(navController: NavHostController, builder: NavGraphBuilder.() -> Unit) {
    NavHost(
        navController = navController,
        startDestination = TodayRoute,
        enterTransition = {
            when {
                isTabSwitch() -> EnterTransition.None
                targetState.destination.slidesUp() -> slideIntoContainer(SlideDirection.Up, tween(SLIDE_UP_MILLIS))
                else -> pageEnter(SlideDirection.Start)
            }
        },
        exitTransition = {
            when {
                isTabSwitch() -> ExitTransition.None
                targetState.destination.slidesUp() -> veilOut(tween(SLIDE_UP_MILLIS), VEIL)
                else -> pageExit(SlideDirection.Start)
            }
        },
        popEnterTransition = {
            when {
                isTabSwitch() -> EnterTransition.None
                initialState.destination.slidesUp() -> unveilIn(tween(SLIDE_UP_MILLIS), VEIL)
                else -> pageEnter(SlideDirection.End)
            }
        },
        popExitTransition = {
            when {
                isTabSwitch() -> ExitTransition.None
                initialState.destination.slidesUp() -> slideOutOfContainer(SlideDirection.Down, tween(SLIDE_UP_MILLIS))
                else -> pageExit(SlideDirection.End)
            }
        },
        builder = builder,
    )
}

/** The longest move; the bottom bar slides for as long, so it never leaves before its tab has. */
internal const val SLIDE_UP_MILLIS = 350

/** Dims the page a workout slides over: they share a background, so its edge wouldn't show. */
private val VEIL = Color.Black.copy(alpha = 0.32f)

private const val PAGE_MILLIS = 300
private const val PAGE_FADE_OUT_MILLIS = 90

/** A page moves this fraction of the screen's width: enough to show the direction. */
private const val PAGE_SLIDE_FRACTION = 10

// The old page is gone before the new one fades in, so their text never overlaps.
private fun AnimatedContentTransitionScope<NavBackStackEntry>.pageEnter(towards: SlideDirection): EnterTransition =
    slideIntoContainer(towards, tween(PAGE_MILLIS)) { it / PAGE_SLIDE_FRACTION } +
        fadeIn(tween(PAGE_MILLIS - PAGE_FADE_OUT_MILLIS, delayMillis = PAGE_FADE_OUT_MILLIS))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.pageExit(towards: SlideDirection): ExitTransition =
    slideOutOfContainer(towards, tween(PAGE_MILLIS)) { it / PAGE_SLIDE_FRACTION } + fadeOut(tween(PAGE_FADE_OUT_MILLIS))

/** Screens you start and finish or cancel, rather than browse to. */
private fun NavDestination.slidesUp(): Boolean =
    hasRoute<SessionRoute>() || hasRoute<SummaryRoute>() || hasRoute<ExercisePickerRoute>() || hasRoute<OnboardingRoute>()

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean =
    initialState.destination.isTab() && targetState.destination.isTab()

private fun NavDestination.isTab(): Boolean = TopLevelDestination.entries.any { isOnTab(it) }

internal fun NavDestination?.isOnTab(destination: TopLevelDestination): Boolean =
    this?.hierarchy?.any { it.hasRoute(destination.route::class) } == true

/** Standard bottom-bar behaviour: one back stack per tab, restored when you return to it. */
internal fun NavHostController.navigateToTab(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
