package com.viktorolsson.spotter.core.model

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

enum class SetType { WARMUP, WORKING, DROP, FAILURE }

enum class PersonalRecordType { ESTIMATED_1RM, REPS_AT_WEIGHT, VOLUME }

enum class RecommendationType { ADD_ACCESSORY, ADD_VOLUME, DELOAD, CHANGE_REP_RANGE, INCREASE_FREQUENCY, VARIATION }

enum class RecommendationStatus { ACTIVE, DISMISSED, APPLIED }

data class WorkoutSession(
    val id: Long,
    val startedAt: Instant,
    val endedAt: Instant?,
    val notes: String?,
    val exercises: List<SessionExercise>,
    /** Set when the session was started from a plan day. */
    val planDayName: String? = null,
    /** A lighter (deload) session; left out of progression and plateau history. */
    val isLighter: Boolean = false,
    /** Check-in before the session, 1 (low) to 5 (great). */
    val readiness: Int? = null,
    /** Rating after the session, 1 (badly) to 5 (great). */
    val feel: Int? = null,
    /** Session effort, 1 to 10. */
    val effort: Int? = null,
) {
    val isActive: Boolean get() = endedAt == null
}

data class SessionExercise(
    val id: Long,
    val exercise: Exercise,
    val position: Int,
    val supersetGroup: Int?,
    val restSeconds: Int?,
    val notes: String?,
    val sets: List<WorkoutSet>,
    /** Set when the exercise came from a plan day. */
    val target: PlanTarget? = null,
    /** Name of the exercise this one replaced in the session, if swapped. */
    val substitutedFromName: String? = null,
    val progressionReason: ProgressionReason? = null,
    /** The 5/3/1 or Strength week this exercise was started as (1–4); null when it runs neither. */
    val cycleWeek: Int? = null,
)

/** Weight is always kg; null weight means bodyweight. */
data class WorkoutSet(
    val id: Long,
    val position: Int,
    val weightKg: Double?,
    val reps: Int?,
    val rir: Int?,
    val setType: SetType,
    val completedAt: Instant?,
    val notes: String?,
    /** The + set of a 5/3/1 or Strength week: as many reps as possible, at least [reps]. */
    val isAmrap: Boolean = false,
) {
    val isCompleted: Boolean get() = completedAt != null
}

/** A completed set from an earlier session, shown greyed out in the "previous" column. */
data class PreviousSet(val weightKg: Double?, val reps: Int?)

data class RestTimer(
    val endsAt: Instant,
    val totalSeconds: Int,
) {
    fun remainingSeconds(now: Instant): Long =
        (((endsAt - now).inWholeMilliseconds + 999) / 1000).coerceAtLeast(0)
}

data class ExerciseSummary(
    val exerciseName: String,
    val completedSets: Int,
    /** Heaviest completed working set, then most reps at that weight. */
    val bestSet: PreviousSet?,
    /** A hold: the best set's reps are seconds. */
    val timed: Boolean = false,
)

data class WorkoutSummary(
    val duration: Duration,
    val completedSets: Int,
    /** Sum of weight × reps over completed non-warm-up sets, in kg (holds don't count). */
    val volumeKg: Double,
    val exercises: List<ExerciseSummary>,
) {
    companion object {
        fun of(session: WorkoutSession, now: Instant = Clock.System.now()): WorkoutSummary {
            val counted = session.exercises.flatMap { ex -> ex.sets.filter { it.isCompleted } }
            val lifted = session.exercises.filterNot { it.exercise.isTimed }.flatMap { ex -> ex.sets.filter { it.isCompleted } }
            return WorkoutSummary(
                duration = (session.endedAt ?: now) - session.startedAt,
                completedSets = counted.size,
                volumeKg = lifted
                    .filter { it.setType != SetType.WARMUP }
                    .sumOf { setVolumeKg(it.weightKg, it.reps) },
                exercises = session.exercises.map { ex ->
                    val done = ex.sets.filter { it.isCompleted }
                    ExerciseSummary(
                        exerciseName = ex.exercise.name,
                        completedSets = done.size,
                        bestSet = done.filter { it.setType != SetType.WARMUP && isLift(it.reps) }
                            .maxWithOrNull(bestSetOrder<WorkoutSet>({ it.weightKg }, { it.reps }))
                            ?.let { PreviousSet(it.weightKg, it.reps) },
                        timed = ex.exercise.isTimed,
                    )
                },
            )
        }
    }
}
