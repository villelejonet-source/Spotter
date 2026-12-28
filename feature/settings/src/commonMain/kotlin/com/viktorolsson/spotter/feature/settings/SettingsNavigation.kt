package com.viktorolsson.spotter.feature.settings

import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable
data object ProfileRoute

fun NavGraphBuilder.profileScreen(
    frame: @Composable (screen: @Composable () -> Unit) -> Unit,
    onOpenPlan: () -> Unit,
    onRebuildPlan: () -> Unit,
    onOpenAccount: (AccountRoute) -> Unit,
) {
    composable<ProfileRoute> {
        frame { SettingsRoute(onOpenPlan = onOpenPlan, onRebuildPlan = onRebuildPlan, onOpenAccount = onOpenAccount) }
    }
}
