package com.viktorolsson.spotter.feature.today

import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable
data object TodayRoute

fun NavGraphBuilder.todayScreen(
    frame: @Composable (screen: @Composable () -> Unit) -> Unit,
    onOpenSession: (sessionId: Long) -> Unit,
    onOpenPlan: () -> Unit,
    onBuildPlan: () -> Unit,
    onOpenLevels: () -> Unit,
    onOpenYearInReview: (year: Int) -> Unit,
    onOpenProfile: () -> Unit,
) {
    composable<TodayRoute> {
        frame {
            TodayRoute(
                onOpenSession = onOpenSession, onOpenPlan = onOpenPlan, onBuildPlan = onBuildPlan,
                onOpenLevels = onOpenLevels, onOpenYearInReview = onOpenYearInReview, onOpenProfile = onOpenProfile,
            )
        }
    }
}
