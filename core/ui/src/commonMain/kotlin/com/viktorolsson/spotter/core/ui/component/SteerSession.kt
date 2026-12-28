package com.viktorolsson.spotter.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.viktorolsson.spotter.core.engine.SetTarget
import com.viktorolsson.spotter.core.engine.SteerPreview
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.model.isTimed
import com.viktorolsson.spotter.core.ui.formatSet
import com.viktorolsson.spotter.core.ui.formatSetCount
import com.viktorolsson.spotter.core.ui.resources.*
import com.viktorolsson.spotter.core.ui.resources.Res
import com.viktorolsson.spotter.core.ui.theme.Dimens
import com.viktorolsson.spotter.core.ui.theme.Spacing
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * "What should be easier today?": a sheet's content, with one lift of the workout as planned and
 * as [preview] says it becomes (left out until loaded). [note] is what else the choice does here.
 */
@Composable
fun SteerSession(
    preview: SteerPreview?,
    initial: SessionSteer?,
    confirmText: String,
    onConfirm: (SessionSteer) -> Unit,
    note: String? = null,
) {
    var picked by rememberSaveable { mutableStateOf(initial) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.SheetPadding).padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            stringResource(Res.string.steer_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        // The choices scroll, so the example and the button stay in view on a small phone or with large text.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            SessionSteer.entries.forEach { steer ->
                OptionCard(
                    title = stringResource(steer.title),
                    subtitle = steer.body?.let { stringResource(it) },
                    selected = steer == picked,
                    onClick = { picked = steer },
                )
            }
            Text(
                listOfNotNull(stringResource(Res.string.steer_progress_note), note).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (preview != null) Example(preview, picked)
        PrimaryButton(confirmText, onClick = { picked?.let(onConfirm) }, enabled = picked != null)
    }
}

@Composable
private fun Example(preview: SteerPreview, picked: SessionSteer?) {
    @Composable
    fun line(label: StringResource, steer: SessionSteer) =
        stringResource(label, formatSets(preview.sets.getValue(steer), preview.unit, preview.exercise.isTimed))
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Text(preview.exercise.name, style = MaterialTheme.typography.titleSmall)
        Text(
            line(Res.string.steer_planned, SessionSteer.AS_PLANNED),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (picked != null) {
            Text(line(Res.string.steer_today, picked), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** "3 sets · 80 kg × 9" when every set is the same, otherwise each set. */
@Composable
private fun formatSets(sets: List<SetTarget>, unit: WeightUnit, timed: Boolean): String {
    val each = sets.map { formatSet(it.weightKg, it.reps, unit, timed) }
    return (if (each.distinct().size == 1) listOf(formatSetCount(sets.size), each.first()) else each).joinToString(" · ")
}

private val SessionSteer.title: StringResource
    get() = when (this) {
        SessionSteer.WEIGHT_AND_SETS -> Res.string.steer_weight_and_sets
        SessionSteer.WEIGHT -> Res.string.steer_weight
        SessionSteer.SETS -> Res.string.steer_sets
        SessionSteer.REPS -> Res.string.steer_reps
        SessionSteer.AS_PLANNED -> Res.string.steer_as_planned
    }

private val SessionSteer.body: StringResource?
    get() = when (this) {
        SessionSteer.WEIGHT_AND_SETS -> Res.string.steer_weight_and_sets_body
        SessionSteer.WEIGHT -> Res.string.steer_weight_body
        SessionSteer.SETS -> Res.string.steer_sets_body
        SessionSteer.REPS -> Res.string.steer_reps_body
        SessionSteer.AS_PLANNED -> null
    }
