package com.viktorolsson.spotter.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * What every tab's screen sits in: room for the bottom bar, and a short fade when another tab
 * was showing before. The fade is over an opaque background, so the old tab never shows through.
 *
 * One remembered instance per app: NavHost rebuilds its graph when its builder captures
 * something new.
 */
internal class TabFrame {
    /** The bar's height, kept while it's away so nothing jumps when it comes back. */
    var barHeight by mutableStateOf(0.dp)

    private var lastTab: TopLevelDestination? = null

    @Composable
    fun Content(tab: TopLevelDestination, screen: @Composable () -> Unit) {
        val alpha = remember {
            val switched = lastTab != null && lastTab != tab
            lastTab = tab
            Animatable(if (switched) TAB_FADE_START else 1f)
        }
        LaunchedEffect(alpha) { alpha.animateTo(1f, tween(TAB_FADE_MILLIS)) }
        val aboveBar = PaddingValues(bottom = barHeight)
        Box(Modifier.background(MaterialTheme.colorScheme.background)) {
            Box(Modifier.graphicsLayer { this.alpha = alpha.value }.padding(aboveBar).consumeWindowInsets(aboveBar)) { screen() }
        }
    }
}

private const val TAB_FADE_MILLIS = 150

/** Not from nothing: a tab that is slow to build would hold its first frame as a blank page. */
private const val TAB_FADE_START = 0.4f
