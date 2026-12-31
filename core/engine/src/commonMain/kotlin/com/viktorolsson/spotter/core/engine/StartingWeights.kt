package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.ExperienceLevel
import com.viktorolsson.spotter.core.model.Sex
import com.viktorolsson.spotter.core.model.UserProfile
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.model.epley
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A set the user reports, e.g. "bench 80 kg × 5". */
data class LiftResult(val weightKg: Double, val reps: Int) {
    /** Epley estimated one-rep max (the app's one rule, a single is its own 1RM); long sets count as [RELIABLE_REPS]. */
    val estimatedOneRepMax: Double get() = epley(weightKg, reps.coerceAtMost(RELIABLE_REPS))

    private companion object {
        /** Past this many reps the formula promises more than a lifter can do heavy. */
        const val RELIABLE_REPS = 12
    }
}

/** What the lifter can do: sets typed in the questionnaire, and the best recent set of each lift in their history. */
data class KnownLifts(
    val bench: LiftResult? = null,
    val squat: LiftResult? = null,
    val deadlift: LiftResult? = null,
    /** By exercise id. */
    val logged: Map<String, LiftResult> = emptyMap(),
) {
    companion object {
        /** How far back from the last time a lift was done its sets say what the lifter can do. */
        val RECENT = 90.days
        /** What's left of a lift not done for longer than [RECENT]. */
        private const val RUSTY = 0.9

        /** What the lifter can do on a lift: the best of its [RECENT] sets, a little less after a long break. */
        fun best(recentSets: List<LiftResult>, lastDone: Instant, now: Instant): LiftResult? =
            recentSets.maxByOrNull { it.estimatedOneRepMax }
                ?.let { if (lastDone < now - RECENT) it.copy(weightKg = it.weightKg * RUSTY) else it }
    }
}

/** The weight a lifter with this 1RM can do for [reps] with [rir] left, rounded down to a loadable one. */
internal fun workingWeightKg(oneRepMaxKg: Double, reps: Int, rir: Int, exercise: Exercise, unit: WeightUnit): Double? =
    LoadFactors.roundDown(oneRepMaxKg / (1 + (reps + rir) / 30.0), exercise, unit)

/**
 * First-session weights ("calibration"). A lift with history starts from it. The rest are
 * estimated from one of three anchor lifts (typed, logged, or worked out from the logged
 * lifts like it), then scaled by movement and equipment. Deliberately conservative
 * (90 %, rounded down): it's much easier to add weight mid-session than to recover
 * from an opening set that's too heavy.
 */
internal class StartingWeights(
    private val profile: UserProfile,
    known: KnownLifts,
    private val ageYears: Int,
    library: List<Exercise>,
) {
    /** By exercise id; a set typed in the questionnaire beats the logged one. */
    private val lifts: Map<String, LiftResult> = known.logged + listOfNotNull(
        known.bench?.let { Anchor.BENCH.exerciseId to it },
        known.squat?.let { Anchor.SQUAT.exerciseId to it },
        known.deadlift?.let { Anchor.DEADLIFT.exerciseId to it },
    )
    private val anchors: Map<Anchor, Double> = Anchor.entries.associateWith { anchor ->
        lifts[anchor.exerciseId]?.estimatedOneRepMax
            ?: fromSimilarLifts(anchor, library)
            ?: (profile.bodyWeightKg * ratio(anchor) * if (ageYears >= 50) 0.85 else 1.0)
    }

    /** The anchor's 1RM as the logged lifts scaled from it put it, on average; null when there are none. */
    private fun fromSimilarLifts(anchor: Anchor, library: List<Exercise>): Double? =
        library.mapNotNull { lift ->
            val logged = lifts[lift.id] ?: return@mapNotNull null
            val (liftAnchor, movementFactor) = LoadFactors.movement(lift) ?: return@mapNotNull null
            val equipmentFactor = LoadFactors.equipment(lift) ?: return@mapNotNull null
            if (liftAnchor == anchor) logged.estimatedOneRepMax / (movementFactor * equipmentFactor) else null
        }.takeIf { it.isNotEmpty() }?.average()

    /** Estimated 1RM as a multiple of bodyweight, by sex and experience (rough population standards). */
    private fun ratio(anchor: Anchor): Double {
        val (new, mid, adv) = when (profile.sex) {
            Sex.MALE -> when (anchor) {
                Anchor.BENCH -> Triple(0.6, 0.9, 1.25)
                Anchor.SQUAT -> Triple(0.8, 1.2, 1.6)
                Anchor.DEADLIFT -> Triple(1.0, 1.5, 2.0)
            }
            Sex.FEMALE -> when (anchor) {
                Anchor.BENCH -> Triple(0.35, 0.55, 0.8)
                Anchor.SQUAT -> Triple(0.6, 0.9, 1.25)
                Anchor.DEADLIFT -> Triple(0.7, 1.1, 1.5)
            }
        }
        return when (profile.experience) {
            ExperienceLevel.NEW -> new
            ExperienceLevel.INTERMEDIATE -> mid
            ExperienceLevel.ADVANCED -> adv
        }
    }

    fun estimateKg(exercise: Exercise, reps: Int, rir: Int): Double? {
        val oneRepMax = oneRepMaxKg(exercise) ?: return null
        return workingWeightKg(oneRepMax * CALIBRATION, reps, rir, exercise, profile.units)
    }

    /** Estimated 1RM of [exercise]: its own typed or logged set, else scaled from its anchor; null when it can't be. */
    fun oneRepMaxKg(exercise: Exercise): Double? {
        lifts[exercise.id]?.let { return it.estimatedOneRepMax }
        val (anchor, movementFactor) = LoadFactors.movement(exercise) ?: return null
        val equipmentFactor = LoadFactors.equipment(exercise) ?: return null
        return anchors.getValue(anchor) * movementFactor * equipmentFactor
    }

    private companion object {
        const val CALIBRATION = 0.9
    }
}
