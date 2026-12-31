package com.viktorolsson.spotter.feature.session

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingFlat
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.viktorolsson.spotter.core.engine.WarmUps
import com.viktorolsson.spotter.core.model.EffortScale
import com.viktorolsson.spotter.core.model.Mechanics
import com.viktorolsson.spotter.core.model.PreviousSet
import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.model.SessionExercise
import com.viktorolsson.spotter.core.model.SetType
import com.viktorolsson.spotter.core.model.UserPreferences
import com.viktorolsson.spotter.core.model.isTimed
import com.viktorolsson.spotter.core.model.label
import com.viktorolsson.spotter.core.ui.component.ConfirmDialog
import com.viktorolsson.spotter.core.ui.component.RestTimePickerDialog
import com.viktorolsson.spotter.core.ui.component.SupersetBadge
import com.viktorolsson.spotter.core.ui.formatClock
import com.viktorolsson.spotter.core.ui.formatEffort
import com.viktorolsson.spotter.core.ui.formatTarget
import com.viktorolsson.spotter.core.ui.label
import com.viktorolsson.spotter.core.ui.theme.Dimens
import com.viktorolsson.spotter.core.ui.theme.Spacing
import com.viktorolsson.spotter.core.ui.theme.SpotterTheme
import com.viktorolsson.spotter.feature.session.resources.Res
import com.viktorolsson.spotter.feature.session.resources.a11y_change_rest
import com.viktorolsson.spotter.feature.session.resources.a11y_exercise_info
import com.viktorolsson.spotter.feature.session.resources.add_set
import com.viktorolsson.spotter.feature.session.resources.col_previous
import com.viktorolsson.spotter.feature.session.resources.col_reps
import com.viktorolsson.spotter.feature.session.resources.col_seconds
import com.viktorolsson.spotter.feature.session.resources.col_set
import com.viktorolsson.spotter.feature.session.resources.exercise_move_down
import com.viktorolsson.spotter.feature.session.resources.exercise_move_up
import com.viktorolsson.spotter.feature.session.resources.exercise_note
import com.viktorolsson.spotter.feature.session.resources.exercise_remove
import com.viktorolsson.spotter.feature.session.resources.exercise_remove_body
import com.viktorolsson.spotter.feature.session.resources.exercise_remove_confirm
import com.viktorolsson.spotter.feature.session.resources.exercise_remove_title
import com.viktorolsson.spotter.feature.session.resources.exercise_rest
import com.viktorolsson.spotter.feature.session.resources.exercise_superset_next
import com.viktorolsson.spotter.feature.session.resources.exercise_superset_remove
import com.viktorolsson.spotter.feature.session.resources.exercise_swap
import com.viktorolsson.spotter.feature.session.resources.exercise_swapped_from
import com.viktorolsson.spotter.feature.session.resources.exercise_target
import com.viktorolsson.spotter.feature.session.resources.exercise_target_rir
import com.viktorolsson.spotter.feature.session.resources.progress_add_reps
import com.viktorolsson.spotter.feature.session.resources.progress_add_time
import com.viktorolsson.spotter.feature.session.resources.progress_bodyweight_top
import com.viktorolsson.spotter.feature.session.resources.progress_calibration
import com.viktorolsson.spotter.feature.session.resources.progress_deload
import com.viktorolsson.spotter.feature.session.resources.progress_first_time
import com.viktorolsson.spotter.feature.session.resources.progress_first_time_timed
import com.viktorolsson.spotter.feature.session.resources.progress_hold_hard
import com.viktorolsson.spotter.feature.session.resources.progress_increase
import com.viktorolsson.spotter.feature.session.resources.progress_increase_easy
import com.viktorolsson.spotter.feature.session.resources.progress_repeat
import com.viktorolsson.spotter.feature.session.resources.progress_reset
import com.viktorolsson.spotter.feature.session.resources.session_more
import com.viktorolsson.spotter.feature.session.resources.warmup_add
import com.viktorolsson.spotter.core.ui.uppercaseLocal
import com.viktorolsson.spotter.core.engine.FiveThreeOne
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.ui.formatWaveWeek
import com.viktorolsson.spotter.core.ui.formatWeight
import org.jetbrains.compose.resources.pluralStringResource
import com.viktorolsson.spotter.feature.session.resources.five31_amrap
import com.viktorolsson.spotter.feature.session.resources.five31_deload_week
import com.viktorolsson.spotter.feature.session.resources.five31_week
import com.viktorolsson.spotter.feature.session.resources.wave_amrap
import com.viktorolsson.spotter.feature.session.resources.wave_week

/**
 * Everything a card can ask the screen to do. One instance serves every card (each
 * callback names the exercise or set it's about), so cards don't recompose when a
 * sibling changes.
 */
@Immutable
internal class ExerciseCardActions(
    val onFieldClick: (setId: Long, SetField) -> Unit,
    val onWarmUps: (exerciseId: Long) -> Unit,
    val onToggleSet: (SessionExercise, setId: Long) -> Unit,
    val onCopyPrevious: (setId: Long, PreviousSet) -> Unit,
    val onAddSet: (exerciseId: Long) -> Unit,
    val onDeleteSet: (setId: Long) -> Unit,
    val onSetType: (setId: Long, SetType) -> Unit,
    val onSetNote: (setId: Long, String) -> Unit,
    val onSwap: (SessionExercise) -> Unit,
    val onExerciseNote: (exerciseId: Long, String) -> Unit,
    val onRest: (exerciseId: Long, seconds: Int) -> Unit,
    val onSupersetNext: (exerciseId: Long) -> Unit,
    val onRemoveSuperset: (exerciseId: Long) -> Unit,
    val onMove: (exerciseId: Long, offset: Int) -> Unit,
    val onRemove: (exerciseId: Long) -> Unit,
)

// Fixed column widths so the header lines up with every row.
internal val SetColumnWidth = 40.dp
internal val WeightColumnWidth = 72.dp
internal val RepsColumnWidth = 56.dp
internal val EffortColumnWidth = 48.dp
internal val CheckColumnWidth = 48.dp

/**
 * One exercise in the workout. [focus] is the keypad target only when it belongs to
 * this card (null otherwise), and [buffer] what's being typed into it, so a keystroke
 * recomposes just the card being edited.
 */
@Composable
internal fun ExerciseCard(
    exercise: SessionExercise,
    isFirst: Boolean,
    isLast: Boolean,
    previous: List<PreviousSet>,
    preferences: UserPreferences,
    focus: KeypadTarget?,
    buffer: String,
    actions: ExerciseCardActions,
    modifier: Modifier = Modifier,
) {
    val timed = exercise.exercise.isTimed
    // Offered one set at a time until the first working set is done, and only when a ramp
    // would actually add sets (an empty-bar working weight has none).
    val canWarmUp = remember(exercise, preferences.weightUnit) {
        val working = exercise.sets.filter { it.setType != SetType.WARMUP }
        exercise.exercise.mechanics == Mechanics.COMPOUND &&
            working.none { it.isCompleted } &&
            working.firstOrNull { it.weightKg != null }?.weightKg
                ?.let { WarmUps.generate(it, exercise.exercise, preferences.weightUnit).isNotEmpty() } == true
    }
    var menuOpen by remember { mutableStateOf(false) }
    var editingNote by rememberSaveable { mutableStateOf(false) }
    var pickingRest by rememberSaveable { mutableStateOf(false) }
    var showingInfo by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val restSeconds = exercise.restSeconds ?: preferences.defaultRestSeconds

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(Dimens.Hairline, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(vertical = Spacing.sm)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = Dimens.CardPadding, end = Spacing.xs),
            ) {
                Column(Modifier.weight(1f)) {
                    if (exercise.supersetGroup != null) SupersetBadge()
                    Text(
                        exercise.exercise.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clickable(onClickLabel = stringResource(Res.string.a11y_exercise_info), role = Role.Button) { showingInfo = true }
                            .semantics { heading() },
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable(onClickLabel = stringResource(Res.string.a11y_change_rest), role = Role.Button) { pickingRest = true }
                        .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
                ) {
                    Icon(
                        Icons.Rounded.Timer,
                        contentDescription = stringResource(Res.string.exercise_rest),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = Spacing.xs),
                    )
                    Text(
                        formatClock(restSeconds.toLong()),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { actions.onSwap(exercise) }) {
                    Icon(Icons.Rounded.SwapHoriz, stringResource(Res.string.exercise_swap))
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Rounded.MoreVert, stringResource(Res.string.session_more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        MenuItem(Res.string.exercise_swap) { menuOpen = false; actions.onSwap(exercise) }
                        if (canWarmUp) MenuItem(Res.string.warmup_add) { menuOpen = false; actions.onWarmUps(exercise.id) }
                        MenuItem(Res.string.exercise_note) { menuOpen = false; editingNote = true }
                        MenuItem(Res.string.exercise_rest) { menuOpen = false; pickingRest = true }
                        if (!isLast) MenuItem(Res.string.exercise_superset_next) { menuOpen = false; actions.onSupersetNext(exercise.id) }
                        if (exercise.supersetGroup != null) {
                            MenuItem(Res.string.exercise_superset_remove) { menuOpen = false; actions.onRemoveSuperset(exercise.id) }
                        }
                        if (!isFirst) MenuItem(Res.string.exercise_move_up) { menuOpen = false; actions.onMove(exercise.id, -1) }
                        if (!isLast) MenuItem(Res.string.exercise_move_down) { menuOpen = false; actions.onMove(exercise.id, 1) }
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.exercise_remove), color = MaterialTheme.colorScheme.error) },
                            onClick = { menuOpen = false; confirmRemove = true },
                        )
                    }
                }
            }
            val week = exercise.cycleWeek
            val trainingMax = exercise.target?.trainingMaxKg
            if (week != null && trainingMax != null) {
                CycleNote(week, trainingMax, exercise.target?.isWave == true, exercise.sets.firstOrNull { it.isAmrap }?.reps, preferences.weightUnit)
            } else exercise.target?.let { target ->
                val range = formatTarget(target.sets, target.repMin, target.repMax, timed)
                // Reps in reserve don't apply to a hold.
                val rir = target.targetRir?.takeUnless { timed }
                Text(
                    if (rir != null) stringResource(Res.string.exercise_target_rir, range, formatEffort(rir, preferences.effortScale))
                    else stringResource(Res.string.exercise_target, range),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.CardPadding),
                )
            }
            exercise.substitutedFromName?.let { from ->
                Text(
                    stringResource(Res.string.exercise_swapped_from, from),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = Dimens.CardPadding),
                )
            }
            exercise.progressionReason?.let { ProgressionNote(it, timed) }
            if (canWarmUp) {
                AssistChip(
                    onClick = { actions.onWarmUps(exercise.id) },
                    label = { Text(stringResource(Res.string.warmup_add)) },
                    leadingIcon = { Icon(Icons.Rounded.Whatshot, contentDescription = null, modifier = Modifier.size(CHIP_ICON_SIZE)) },
                    modifier = Modifier.padding(horizontal = Dimens.CardPadding),
                )
            }
            exercise.notes?.let { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.CardPadding, vertical = Spacing.xxs),
                )
            }

            SetHeader(preferences, timed)

            var workingNumber = 0
            exercise.sets.forEach { set ->
                if (set.setType != SetType.WARMUP) workingNumber++
                // Keyed, so a row's swipe state leaves with its set instead of landing on the next one.
                key(set.id) {
                    SetRow(
                        set = set,
                        workingNumber = if (set.setType == SetType.WARMUP) 0 else workingNumber,
                        // Working sets line up with last time's working sets; warm-ups have no "previous".
                        previous = if (set.setType == SetType.WARMUP) null else previous.getOrNull(workingNumber - 1),
                        unit = preferences.weightUnit,
                        timed = timed,
                        effortScale = preferences.effortScale,
                        focusedField = focus?.takeIf { it.setId == set.id }?.field,
                        buffer = buffer,
                        onFieldClick = { actions.onFieldClick(set.id, it) },
                        onToggle = { actions.onToggleSet(exercise, set.id) },
                        onCopyPrevious = { actions.onCopyPrevious(set.id, it) },
                        onDelete = { actions.onDeleteSet(set.id) },
                        onTypeChange = { actions.onSetType(set.id, it) },
                        onNote = { actions.onSetNote(set.id, it) },
                    )
                }
            }

            TextButton(
                onClick = { actions.onAddSet(exercise.id) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Text(stringResource(Res.string.add_set), modifier = Modifier.padding(start = Spacing.xs))
            }
        }
    }

    if (showingInfo) ExerciseInfoSheet(exercise.exercise, onDismiss = { showingInfo = false })
    if (editingNote) {
        TextInputDialog(
            title = stringResource(Res.string.exercise_note),
            initial = exercise.notes.orEmpty(),
            onSave = { actions.onExerciseNote(exercise.id, it); editingNote = false },
            onDismiss = { editingNote = false },
        )
    }
    if (pickingRest) {
        RestTimePickerDialog(
            title = stringResource(Res.string.exercise_rest),
            selectedSeconds = restSeconds,
            onSelect = { actions.onRest(exercise.id, it); pickingRest = false },
            onDismiss = { pickingRest = false },
        )
    }
    if (confirmRemove) {
        ConfirmDialog(
            title = stringResource(Res.string.exercise_remove_title, exercise.exercise.name),
            text = stringResource(Res.string.exercise_remove_body),
            confirmText = stringResource(Res.string.exercise_remove_confirm),
            onConfirm = { confirmRemove = false; actions.onRemove(exercise.id) },
            onDismiss = { confirmRemove = false },
            destructive = true,
        )
    }
}

/** A 5/3/1 or Strength ([isWave]) lift: its week and training max, and what the AMRAP set asks for. */
@Composable
private fun CycleNote(week: Int, trainingMaxKg: Double, isWave: Boolean, amrapReps: Int?, unit: WeightUnit) {
    Column(Modifier.padding(horizontal = Dimens.CardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        val max = formatWeight(trainingMaxKg, unit)
        Text(
            when {
                isWave -> stringResource(Res.string.wave_week, formatWaveWeek(week), max)
                week >= FiveThreeOne.DELOAD_WEEK -> stringResource(Res.string.five31_deload_week, max)
                else -> stringResource(Res.string.five31_week, week, max)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (amrapReps != null) {
            Text(
                if (isWave) stringResource(Res.string.wave_amrap, amrapReps) else pluralStringResource(Res.plurals.five31_amrap, amrapReps, amrapReps),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Explains the pre-filled target, so progression never feels like a black box. */
@Composable
private fun ProgressionNote(reason: ProgressionReason, timed: Boolean) {
    val (text, icon, emphasised) = when (reason) {
        ProgressionReason.CALIBRATION -> Triple(Res.string.progress_calibration, Icons.Rounded.Tune, false)
        ProgressionReason.FIRST_TIME ->
            Triple(if (timed) Res.string.progress_first_time_timed else Res.string.progress_first_time, Icons.Rounded.Tune, false)
        ProgressionReason.INCREASE_WEIGHT -> Triple(Res.string.progress_increase, Icons.AutoMirrored.Rounded.TrendingUp, true)
        ProgressionReason.INCREASE_TOO_EASY -> Triple(Res.string.progress_increase_easy, Icons.AutoMirrored.Rounded.TrendingUp, true)
        ProgressionReason.ADD_REPS ->
            Triple(if (timed) Res.string.progress_add_time else Res.string.progress_add_reps, Icons.AutoMirrored.Rounded.TrendingUp, false)
        ProgressionReason.HOLD_TOO_HARD -> Triple(Res.string.progress_hold_hard, Icons.AutoMirrored.Rounded.TrendingFlat, false)
        ProgressionReason.REPEAT -> Triple(Res.string.progress_repeat, Icons.AutoMirrored.Rounded.TrendingFlat, false)
        ProgressionReason.RESET_AFTER_MISSES -> Triple(Res.string.progress_reset, Icons.AutoMirrored.Rounded.TrendingDown, false)
        ProgressionReason.BODYWEIGHT_TOP_OF_RANGE -> Triple(Res.string.progress_bodyweight_top, Icons.AutoMirrored.Rounded.TrendingUp, true)
        ProgressionReason.DELOAD -> Triple(Res.string.progress_deload, Icons.AutoMirrored.Rounded.TrendingDown, false)
    }
    val color = if (emphasised) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        modifier = Modifier.padding(horizontal = Dimens.CardPadding, vertical = Spacing.xxs),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(Dimens.IconSmall))
        Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = color)
    }
}

@Composable
private fun MenuItem(label: StringResource, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = onClick)
}

@Composable
private fun SetHeader(preferences: UserPreferences, timed: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.sm)
            .padding(top = Spacing.sm, bottom = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        HeaderCell(stringResource(Res.string.col_set), Modifier.width(SetColumnWidth))
        HeaderCell(stringResource(Res.string.col_previous), Modifier.weight(1f))
        HeaderCell(preferences.weightUnit.label, Modifier.width(WeightColumnWidth))
        HeaderCell(stringResource(if (timed) Res.string.col_seconds else Res.string.col_reps), Modifier.width(RepsColumnWidth))
        if (preferences.effortScale != EffortScale.OFF) HeaderCell(preferences.effortScale.label(), Modifier.width(EffortColumnWidth))
        Box(Modifier.width(CheckColumnWidth))
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, modifier: Modifier) {
    Text(
        text.uppercaseLocal(),
        // Tracked in less than other labels: the columns are narrow.
        style = SpotterTheme.type.label.copy(letterSpacing = HEADER_TRACKING),
        color = SpotterTheme.colors.faint,
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        modifier = modifier,
    )
}

private val CHIP_ICON_SIZE = 18.dp
private val HEADER_TRACKING = 0.04.em
