package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.MovementPattern
import com.viktorolsson.spotter.core.model.WeightUnit

/**
 * The Strength program's wave for one lift: four weeks, each a different mix of weight and reps, as
 * percentages of its training max (about 90 % of its 1RM). A + set is as many reps as possible:
 *
 * | Week | Sets |
 * |---|---|
 * | 1 (ramp) | 80 % × 8, 87.5 % × 6, 95 % × 3+ |
 * | 2 (volume) | 87.5 % × 5, five sets (three for hinges, which cost the most to recover from) |
 * | 3 (heavy) | 85 % × 5, 92.5 % × 3, 100 % × 2+, then 75 % × 8 |
 * | 4 (light) | 60 % × 5, three sets |
 *
 * After week 4 the training max goes up as in 5/3/1, and once more after a week 1 whose + set beat
 * its reps by [EASY_REPS]. A missed week is repeated; missed again, it lowers the training max by
 * 10 %. Each lift moves through its own weeks, one per session of it.
 */
object StrengthWave {
    private const val LIGHT_WEEK = FiveThreeOne.DELOAD_WEEK
    private const val EASY_REPS = 3

    /** What a plan row says for a lift whose sets differ by week, for the time estimate and older apps. */
    internal const val SETS = 4
    internal val REPS = 2..8

    private val patterns = setOf(MovementPattern.HORIZONTAL_PUSH, MovementPattern.VERTICAL_PUSH, MovementPattern.SQUAT, MovementPattern.HINGE)

    /** Presses, squats and deadlifts: heavy low-rep pulling mostly turns into loose form. */
    internal fun suits(exercise: Exercise): Boolean = exercise.movementPattern in patterns

    private class Step(val percent: Double, val reps: Int, val amrap: Boolean = false)

    private fun steps(week: Int, exercise: Exercise): List<Step> = when (week) {
        1 -> listOf(Step(0.80, 8), Step(0.875, 6), Step(0.95, 3, amrap = true))
        2 -> List(if (exercise.movementPattern == MovementPattern.HINGE) 3 else 5) { Step(0.875, 5) }
        3 -> listOf(Step(0.85, 5), Step(0.925, 3), Step(1.0, 2, amrap = true), Step(0.75, 8))
        else -> List(3) { Step(0.60, 5) }
    }

    fun targets(trainingMaxKg: Double, week: Int, exercise: Exercise, unit: WeightUnit): List<SetTarget> =
        steps(week, exercise).map { SetTarget(LoadFactors.snap(trainingMaxKg * it.percent, exercise, unit), it.reps, it.amrap) }

    /** Whether the set that decides [week] was done as planned; null when it wasn't done. A lighter weight is a miss. */
    private fun passed(trainingMaxKg: Double, week: Int, done: List<SetTarget>, exercise: Exercise, unit: WeightUnit): Boolean? {
        val planned = targets(trainingMaxKg, week, exercise, unit)
        val asked = askedSet(planned)
        val set = decidingSet(planned, done) ?: return null
        return set.reps >= asked.reps && (set.weightKg ?: 0.0) >= (asked.weightKg ?: 0.0) - WEIGHT_TOLERANCE_KG
    }

    /** Whether an earlier [week] with the sets [done] missed today's weight: one that was heavier was before a reset. */
    fun missed(trainingMaxKg: Double, week: Int, done: List<SetTarget>, exercise: Exercise, unit: WeightUnit): Boolean {
        val planned = targets(trainingMaxKg, week, exercise, unit)
        val heavier = (decidingSet(planned, done)?.weightKg ?: 0.0) > (askedSet(planned).weightKg ?: 0.0) + WEIGHT_TOLERANCE_KG
        return !heavier && passed(trainingMaxKg, week, done, exercise, unit) == false
    }

    private fun askedSet(planned: List<SetTarget>): SetTarget = planned.firstOrNull { it.amrap } ?: planned.last()

    /** The + set, or in a week without one the last set. */
    private fun decidingSet(planned: List<SetTarget>, done: List<SetTarget>): SetTarget? =
        if (planned.any { it.amrap }) done.firstOrNull { it.amrap } else done.getOrNull(planned.lastIndex)

    /**
     * The training max and week after a session of [week] with the working sets [done].
     * [missedBefore]: the session before it missed the same week.
     */
    fun advance(
        trainingMaxKg: Double, week: Int, done: List<SetTarget>, missedBefore: Boolean, exercise: Exercise, unit: WeightUnit,
    ): Pair<Double, Int> {
        val raised = FiveThreeOne.raised(trainingMaxKg, exercise, unit)
        if (week >= LIGHT_WEEK) return raised to 1
        val planned = targets(trainingMaxKg, week, exercise, unit)
        return when (passed(trainingMaxKg, week, done, exercise, unit)) {
            null -> trainingMaxKg to week
            false -> (if (missedBefore) FiveThreeOne.lowered(trainingMaxKg, exercise, unit) else trainingMaxKg) to week
            true -> {
                val easy = week == 1 && decidingSet(planned, done)!!.reps >= planned.last().reps + EASY_REPS
                (if (easy) raised else trainingMaxKg) to week + 1
            }
        }
    }

    /** Smaller than any plate step: only for weights that went through a unit conversion. */
    private const val WEIGHT_TOLERANCE_KG = 0.01
}
