package com.viktorolsson.spotter.feature.session

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.viktorolsson.spotter.core.ui.PreviewData
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals

/** The workout must not turn into an empty page while its screen slides away. */
@RunWith(AndroidJUnit4::class)
class LastActiveTest {
    @get:Rule
    val compose = createComposeRule()

    private val active = SessionUiState(loading = false, session = PreviewData.session(finished = false))
    private var latest by mutableStateOf(SessionUiState())
    private lateinit var shown: SessionUiState

    private fun show(state: SessionUiState): SessionUiState {
        latest = state
        compose.waitForIdle()
        return shown
    }

    @Test
    fun keepsTheWorkoutOnceItIsFinishedOrDiscarded() {
        compose.setContent { shown = lastActive(latest) }

        assertEquals(active, show(active))
        assertEquals(active, show(SessionUiState(loading = false, session = PreviewData.session(finished = true))))
        assertEquals(active, show(SessionUiState(loading = false, session = null)))
    }

    @Test
    fun followsEveryChangeWhileTheWorkoutIsActive() {
        compose.setContent { shown = lastActive(latest) }
        show(active)

        val edited = active.copy(session = active.session?.copy(notes = "Felt strong"))
        assertEquals(edited, show(edited))
    }

    @Test
    fun aLateTapDoesNothing() {
        var leaving by mutableStateOf(false)
        var taps = 0
        compose.setContent {
            Box(if (leaving) Modifier.ignoreTouches() else Modifier) { Button(onClick = { taps++ }) { Text("Set 1") } }
        }

        compose.onNodeWithText("Set 1").performTouchInput { click() }
        leaving = true
        compose.onNodeWithText("Set 1").performTouchInput { click() }
        assertEquals(1, taps)
    }
}
