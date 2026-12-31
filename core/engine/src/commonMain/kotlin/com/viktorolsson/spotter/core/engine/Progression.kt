package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.Mechanics
import com.viktorolsson.spotter.core.model.MovementPattern
import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.model.isTimed
import com.viktorolsson.spotter.core.model.toKg
import kotlin.math.roundToInt

/** A completed working set from history. Weight null = bodyweight. */
data class LoggedSet(val weightKg: Double?, val reps: Int, val rir: Int? = null)

data class ProgressionInput(
    val exercise: Exercise,
    val rule: ProgressionRule,
    val sets: Int,
    val repMin: Int,
    val repMax: Int,
    val targetRir: Int?,
    /** Working sets per past session, most recent first; usually the last two sessions. */
    val history: List<List<LoggedSet>>,
    /** Calibration estimate used when there's no history. */
    val startingWeightKg: Double?,
    val unit: WeightUnit,
    /** Positions in [history] of rough days (see isRoughDay): they never count as a miss or a hold. */
    val roughDays: Set<Int> = emptySet(),
    /** What the lifter can do, when [history] was for another rep range (another program or day) and its weights don't fit. */
    val carriedOver: LiftResult? = null,
)

/** One set to do; [amrap] is a 5/3/1 last set, as many reps as possible from [reps]. */
data class SetTarget(val weightKg: Double?, val reps: Int, val amrap: Boolean = false)

data class ProgressionTarget(val sets: List<SetTarget>, val reason: ProgressionReason)

/**
 * Next session's targets for one exercise. Every outcome carries a reason the UI can
 * explain ("all sets hit 12 last time, so +2.5 kg").
 *
 * - Double progression: climb the rep range at a fixed weight; once every set reaches
 *   the top, add the smallest sensible increment and drop to the bottom of the range.
 * - Linear: add weight every session the target reps are hit on every set.
 * - Both: two misses in a row reset the weight by 10 %; logged RIR far from the target
 *   holds back an increase (too hard) or adds one (too easy). RIR autoregulation is double
 *   progression (it has these RIR checks too).
 * - None: last session's weight and reps again; nothing changes on its own.
 * - Rough days (a low check-in): one that earned an increase counts, without the RIR hold;
 *   one that didn't is skipped, so targets come from the last normal session. They never
 *   count towards two misses in a row.
 * - A new rep range starts from what the lifter did in the old one: the weight their
 *   estimated 1RM gives for the new reps.
 */
object Progression {
    private const val RESET_FACTOR = 0.9
    /** RIR this far off target counts as "much harder/easier than planned". */
    private const val RIR_TOLERANCE = 2
    /** Reps left in reserve when the plan doesn't say. */
    private const val DEFAULT_RIR = 2
    /** Holds climb their range in seconds, a few at a time. */
    const val TIMED_STEP_SECONDS = 5

    fun next(input: ProgressionInput): ProgressionTarget {
        val last = input.history.firstOrNull()
        if (last.isNullOrEmpty()) return firstTime(input)
        val weight = last.mapNotNull { it.weightKg }.maxOrNull()
        if (input.rule == ProgressionRule.NONE) return holdAt(input, last, weight, ProgressionReason.REPEAT)
        if (weight == null) return bodyweight(input, last)
        if (input.carriedOver != null) {
            val carried = workingWeightKg(input.carriedOver.estimatedOneRepMax, targetReps(input), input.targetRir ?: DEFAULT_RIR, input.exercise, input.unit)
            return uniform(input, carried ?: weight, targetReps(input), ProgressionReason.CALIBRATION)
        }

        val lastRough = 0 in input.roughDays
        if (lastRough && !hitTarget(input, last)) {
            val normal = input.copy(history = normalDays(input), roughDays = emptySet())
            // Nothing normal to go on: try the same weight again at the usual target.
            return if (normal.history.isEmpty()) uniform(input, weight, targetReps(input), ProgressionReason.REPEAT) else next(normal)
        }

        val normalDays = normalDays(input)
        val missedTwice = normalDays.size >= 2 && normalDays.take(2).all { missed(input, it) }
        if (missedTwice) {
            val reset = LoadFactors.roundDown(weight * RESET_FACTOR, input.exercise, input.unit) ?: weight
            return uniform(input, reset, targetReps(input), ProgressionReason.RESET_AFTER_MISSES)
        }

        val rir = averageRir(last)
        val tooHard = !lastRough && rir != null && input.targetRir != null && rir <= input.targetRir - RIR_TOLERANCE
        val tooEasy = rir != null && input.targetRir != null && rir >= input.targetRir + RIR_TOLERANCE
        val earnedIncrease = hitTarget(input, last)

        return when {
            earnedIncrease && tooHard -> holdAt(input, last, weight, ProgressionReason.HOLD_TOO_HARD)
            earnedIncrease -> uniform(input, increase(input, weight), targetReps(input), ProgressionReason.INCREASE_WEIGHT)
            tooEasy -> uniform(input, increase(input, weight), targetReps(input), ProgressionReason.INCREASE_TOO_EASY)
            input.rule == ProgressionRule.LINEAR || missed(input, last) ->
                uniform(input, weight, targetReps(input), ProgressionReason.REPEAT)
            else -> holdAt(input, last, weight, ProgressionReason.ADD_REPS)
        }
    }

    private fun normalDays(input: ProgressionInput): List<List<LoggedSet>> =
        input.history.filterIndexed { i, _ -> i !in input.roughDays }

    /** Linear progression works at one fixed rep target inside the range. */
    private fun targetReps(input: ProgressionInput): Int = firstReps(input.rule, input.repMin, input.repMax)

    /** The reps a session at a new weight aims for: mid-range for linear, the bottom otherwise. */
    fun firstReps(rule: ProgressionRule, repMin: Int, repMax: Int): Int = when (rule) {
        ProgressionRule.LINEAR -> repMin + (repMax - repMin) / 2
        else -> repMin
    }

    private fun hitTarget(input: ProgressionInput, sets: List<LoggedSet>): Boolean {
        if (sets.size < input.sets) return false
        val needed = if (input.rule == ProgressionRule.LINEAR) targetReps(input) else input.repMax
        return sets.take(input.sets).all { it.reps >= needed }
    }

    /** A miss: most sets fell short of the target (linear) or the bottom of the range (double). */
    private fun missed(input: ProgressionInput, sets: List<LoggedSet>): Boolean {
        val floor = if (input.rule == ProgressionRule.LINEAR) targetReps(input) else input.repMin
        return sets.count { it.reps < floor } * 2 > sets.size
    }

    /** One more rep per session, or a few more seconds for a hold. */
    private fun repStep(input: ProgressionInput): Int = if (input.exercise.isTimed) TIMED_STEP_SECONDS else 1

    /** Same weight, one more rep (or a longer hold) per set than last time, within the range. */
    private fun holdAt(input: ProgressionInput, last: List<LoggedSet>, weight: Double?, reason: ProgressionReason) =
        ProgressionTarget(
            List(input.sets) { i ->
                val previous = (last.getOrNull(i) ?: last.last()).reps
                val reps = if (reason == ProgressionReason.ADD_REPS) previous + repStep(input) else previous
                SetTarget(weight, reps.coerceIn(input.repMin, input.repMax))
            },
            reason,
        )

    private fun bodyweight(input: ProgressionInput, last: List<LoggedSet>): ProgressionTarget {
        val atTop = last.size >= input.sets && last.all { it.reps >= input.repMax }
        return ProgressionTarget(
            List(input.sets) { i ->
                val previous = (last.getOrNull(i) ?: last.last()).reps
                SetTarget(null, if (atTop) input.repMax else (previous + repStep(input)).coerceIn(input.repMin, input.repMax))
            },
            if (atTop) ProgressionReason.BODYWEIGHT_TOP_OF_RANGE else ProgressionReason.ADD_REPS,
        )
    }

    private fun firstTime(input: ProgressionInput) = uniform(
        input,
        input.startingWeightKg,
        targetReps(input),
        if (input.startingWeightKg != null) ProgressionReason.CALIBRATION else ProgressionReason.FIRST_TIME,
    )

    private fun uniform(input: ProgressionInput, weightKg: Double?, reps: Int, reason: ProgressionReason) =
        ProgressionTarget(List(input.sets) { SetTarget(weightKg, reps) }, reason)

    private fun averageRir(sets: List<LoggedSet>): Double? =
        sets.mapNotNull { it.rir }.takeIf { it.isNotEmpty() }?.average()

    /**
     * +2.5 kg (5 lb) for most lifts, the next dumbbell for handheld work, and a bigger
     * +5 kg (10 lb) jump for linear lower-body lifts, which progress fastest.
     */
    fun increment(exercise: Exercise, rule: ProgressionRule, unit: WeightUnit): Double {
        val lowerBodyCompound = exercise.mechanics == Mechanics.COMPOUND && exercise.movementPattern in setOf(
            MovementPattern.SQUAT, MovementPattern.HINGE, MovementPattern.HIP_THRUST,
        )
        val step = LoadFactors.step(exercise, unit)
        return unit.toKg(if (rule == ProgressionRule.LINEAR && lowerBodyCompound) step * 2 else step)
    }

    private fun increase(input: ProgressionInput, weightKg: Double): Double =
        LoadFactors.snap(weightKg + increment(input.exercise, input.rule, input.unit), input.exercise, input.unit)
}

/** Makes a workout's targets easier: a whole deload week, or the part of one session the person chose. */
object Deload {
    private const val SET_FACTOR = 0.6
    private const val WEIGHT_FACTOR = 0.9
    private const val REP_FACTOR = 0.8

    /** Deload week: about 60 % of the sets at 90 % of the weight, reps at the bottom of the range. */
    fun lighten(sets: List<SetTarget>, exercise: Exercise, repMin: Int, unit: WeightUnit): List<SetTarget> =
        fewerSets(sets).map { SetTarget(lighterWeight(it.weightKg, exercise, unit), repMin) }

    /**
     * One session with only what [steer] names made easier. An eased set is never an AMRAP: that's
     * an all-out effort. [lifted] is the share of the planned weight the sets already done had: an
     * easier set doesn't ask for more of it than that.
     */
    fun ease(sets: List<SetTarget>, steer: SessionSteer, exercise: Exercise, unit: WeightUnit, lifted: Double = 1.0): List<SetTarget> {
        fun lighter(set: SetTarget) = SetTarget(lighterWeight(set.weightKg, exercise, unit), set.reps)
        val eased = when (steer) {
            SessionSteer.AS_PLANNED -> sets
            SessionSteer.WEIGHT_AND_SETS -> fewerSets(sets).map(::lighter)
            SessionSteer.WEIGHT -> sets.map(::lighter)
            SessionSteer.SETS -> fewerSets(sets).map { it.copy(amrap = false) }
            SessionSteer.REPS -> sets.map { SetTarget(it.weightKg, fewerReps(it.reps, exercise)) }
        }
        if (steer == SessionSteer.AS_PLANNED || lifted >= 1) return eased
        return eased.zip(sets) { set, planned ->
            val limit = lighterWeight(planned.weightKg, exercise, unit, lifted)
            set.copy(weightKg = set.weightKg?.let { kg -> minOf(kg, limit ?: kg) })
        }
    }

    private fun fewerSets(sets: List<SetTarget>): List<SetTarget> =
        sets.take((sets.size * SET_FACTOR).roundToInt().coerceAtLeast(2))

    // Never above the planned weight: rounding stops at the empty bar, which can be heavier than a light one.
    private fun lighterWeight(kg: Double?, exercise: Exercise, unit: WeightUnit, factor: Double = WEIGHT_FACTOR): Double? =
        kg?.let { (LoadFactors.roundDown(it * factor, exercise, unit) ?: it).coerceAtMost(it) }

    /** At least one rep (or one step of a hold) fewer, down to a single one. */
    private fun fewerReps(reps: Int, exercise: Exercise): Int {
        val step = if (exercise.isTimed) Progression.TIMED_STEP_SECONDS else 1
        return ((reps * REP_FACTOR / step).roundToInt() * step).coerceAtMost(reps - step).coerceAtLeast(minOf(step, reps))
    }
}

/** What each [SessionSteer] choice does to one exercise of the workout, to show before choosing. */
data class SteerPreview(val exercise: Exercise, val sets: Map<SessionSteer, List<SetTarget>>, val unit: WeightUnit)
