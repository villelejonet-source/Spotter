package com.viktorolsson.spotter.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.viktorolsson.spotter.core.engine.SteerPreview
import com.viktorolsson.spotter.core.model.LOW_CHECK_IN
import com.viktorolsson.spotter.core.model.Readiness
import com.viktorolsson.spotter.core.model.SessionAdvice
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.ui.component.FeelPicker
import com.viktorolsson.spotter.core.ui.component.SteerSession
import com.viktorolsson.spotter.core.ui.resources.steer_as_planned
import com.viktorolsson.spotter.core.ui.resources.steer_open
import com.viktorolsson.spotter.core.ui.theme.Dimens
import com.viktorolsson.spotter.core.ui.theme.Spacing
import com.viktorolsson.spotter.feature.today.resources.*
import com.viktorolsson.spotter.feature.today.resources.Res
import org.jetbrains.compose.resources.stringResource
import com.viktorolsson.spotter.core.ui.resources.Res as CoreRes

/**
 * "How do you feel today?" before a planned workout starts. A low score asks what should be
 * easier today, and "Make it easier" asks it on any other day; [canSteer] is off when there's
 * nothing to choose (a deload week is already easier, a free workout has no plan). [onStart]
 * gets the score (null when skipped) and the choice (null when it wasn't asked).
 *
 * With a readiness from the health store ([measured]) the sheet opens on what was measured:
 * the matching face is picked and the suggestion is one tap away. The faces stay, so the
 * person can answer for themselves instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CheckInSheet(
    canSteer: Boolean,
    preview: SteerPreview?,
    measured: Readiness?,
    onStart: (readiness: Int?, steer: SessionSteer?) -> Unit,
    onDismiss: () -> Unit,
) {
    var readiness by rememberSaveable { mutableStateOf<Int?>(null) }
    var steering by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        if (steering) {
            SteerSession(
                preview = preview,
                initial = SessionSteer.WEIGHT_AND_SETS,
                confirmText = stringResource(Res.string.checkin_start),
                onConfirm = { onStart(readiness ?: measured?.level?.checkIn, it) },
            )
        } else {
            CheckInContent(
                canSteer = canSteer,
                measured = measured,
                onPick = { picked ->
                    if (picked <= LOW_CHECK_IN && canSteer) {
                        readiness = picked
                        steering = true
                    } else {
                        onStart(picked, null)
                    }
                },
                onSteer = { steering = true },
                onStart = { onStart(it, null) },
                onRest = onDismiss,
            )
        }
    }
}

/** The faces (with what was measured, if anything) and the ways on from them. */
@Composable
internal fun CheckInContent(
    canSteer: Boolean,
    measured: Readiness? = null,
    onPick: (Int) -> Unit,
    onSteer: () -> Unit,
    onStart: (readiness: Int?) -> Unit,
    onRest: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.SheetPadding).padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Text(
            stringResource(Res.string.checkin_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        if (measured != null) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(readinessTitle(measured.level), style = MaterialTheme.typography.titleMedium)
                Text(readinessSummary(measured), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        FeelPicker(selected = measured?.level?.checkIn, onSelect = onPick)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (measured != null) {
                // Its buttons start the workout too, so "Skip" has nothing left to mean.
                Suggestion(measured, canSteer, onSteer, onStart = { onStart(measured.level.checkIn) }, onRest)
            } else {
                if (canSteer) SteerButton(onSteer)
                TextButton(onClick = { onStart(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.checkin_skip))
                }
            }
        }
    }
}

/** What the measured readiness suggests, each choice one tap away. */
@Composable
private fun Suggestion(measured: Readiness, canSteer: Boolean, onSteer: () -> Unit, onStart: () -> Unit, onRest: () -> Unit) {
    if (!canSteer || measured.advice == SessionAdvice.AS_PLANNED) {
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.checkin_start)) }
        if (canSteer) SteerButton(onSteer)
        return
    }
    Text(adviceText(measured.advice), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onSteer, modifier = Modifier.fillMaxWidth()) { Text(stringResource(CoreRes.string.steer_open)) }
    OutlinedButton(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text(stringResource(CoreRes.string.steer_as_planned)) }
    if (measured.advice == SessionAdvice.REST_OR_LIGHT) {
        TextButton(onClick = onRest, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.checkin_rest)) }
    }
}

@Composable
private fun SteerButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(CoreRes.string.steer_open)) }
}
