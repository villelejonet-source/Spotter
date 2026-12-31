package com.viktorolsson.spotter.core.data.repository

import com.viktorolsson.spotter.core.data.db.dao.WorkoutDao
import com.viktorolsson.spotter.core.data.db.entity.RecordWithExercise
import com.viktorolsson.spotter.core.data.db.entity.SessionWithExercises
import com.viktorolsson.spotter.core.data.db.toModel
import com.viktorolsson.spotter.core.engine.KnownLifts
import com.viktorolsson.spotter.core.engine.LiftResult
import com.viktorolsson.spotter.core.engine.MuscleBalance
import com.viktorolsson.spotter.core.model.FEEL_WINDOW_DAYS
import com.viktorolsson.spotter.core.model.FeelSummary
import com.viktorolsson.spotter.core.model.isRoughDay
import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.ExerciseSessionLog
import com.viktorolsson.spotter.core.model.Goal
import com.viktorolsson.spotter.core.model.MuscleVolume
import com.viktorolsson.spotter.core.model.PersonalRecord
import com.viktorolsson.spotter.core.model.SetType
import com.viktorolsson.spotter.core.model.TIMED_EXERCISE_IDS
import com.viktorolsson.spotter.core.model.WorkoutSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Read side of workouts: finished sessions, per-exercise history, records and weekly volume.
 * Mapping whole sessions to models is the heavy part, so those flows run on Default.
 */
class HistoryRepository(
    private val dao: WorkoutDao,
    private val clock: Clock,
) {
    /** Every finished session. Prefer [observeFinishedSessionsBetween] or [observeRecentFinished] for a screen. */
    fun observeFinishedSessions(): Flow<List<WorkoutSession>> =
        dao.observeFinishedSessions().map { it.map(SessionWithExercises::toModel) }.flowOn(Dispatchers.Default)

    /** Finished sessions started in [start, end), newest first (e.g. one calendar month). */
    fun observeFinishedSessionsBetween(start: Instant, end: Instant): Flow<List<WorkoutSession>> =
        dao.observeFinishedSessionsBetween(start, end).map { it.map(SessionWithExercises::toModel) }.flowOn(Dispatchers.Default)

    /** How many workouts have been finished, ever. */
    fun observeFinishedCount(): Flow<Int> = dao.observeFinishedCount()

    /** The [limit] most recent finished sessions, newest first. */
    fun observeRecentFinished(limit: Int): Flow<List<WorkoutSession>> =
        dao.observeRecentFinished(limit).map { it.map(SessionWithExercises::toModel) }.flowOn(Dispatchers.Default)

    /** Each session the exercise was done in, oldest first. */
    fun observeExerciseLogs(exerciseId: String): Flow<List<ExerciseSessionLog>> =
        dao.observeExerciseSets(exerciseId).map { rows ->
            rows.groupBy { it.sessionId }.map { (sessionId, sets) ->
                val first = sets.first()
                ExerciseSessionLog(
                    sessionId, first.startedAt, sets.map { it.set.toModel() }, timed = exerciseId in TIMED_EXERCISE_IDS,
                    lighter = first.isDeload, roughDay = isRoughDay(first.isDeload, first.readiness, first.feel),
                )
            }
        }.flowOn(Dispatchers.Default)

    /** How workouts in the last [FEEL_WINDOW_DAYS] days felt; null when none was rated. */
    fun observeFeel(): Flow<FeelSummary?> =
        dao.observeCheckInsSince(clock.now() - FEEL_WINDOW_DAYS.days).map { rows -> FeelSummary.of(rows.map { it.readiness to it.feel }) }

    fun observeLoggedExercises(): Flow<List<LoggedExerciseSummary>> =
        dao.observeLoggedExercises().map { rows ->
            rows.map { LoggedExerciseSummary(it.exercise.toModel(), it.lastDone, it.sessionCount) }
        }

    fun observeRecentRecords(limit: Int = 10): Flow<List<PersonalRecord>> =
        dao.observeRecentRecords(limit).map { it.map(RecordWithExercise::toModel) }

    fun observeSessionRecords(sessionId: Long): Flow<List<PersonalRecord>> =
        dao.observeSessionRecords(sessionId).map { it.map(RecordWithExercise::toModel) }

    fun observeExerciseRecords(exerciseId: String): Flow<List<PersonalRecord>> =
        dao.observeExerciseRecords(exerciseId).map { it.map(RecordWithExercise::toModel) }

    /** What the lifter can do on each lift they've logged, by exercise id, whatever program it was for. */
    suspend fun knownLifts(): Map<String, LiftResult> = dao.knownLifts(clock.now())

    /** Working sets per muscle group over the last 7 days, against the goal's target. */
    fun observeWeeklyVolume(goal: Goal?): Flow<List<MuscleVolume>> =
        dao.observeFinishedSessionsSince(clock.now().minus(7.days)).map { sessions ->
            val sets: List<Exercise> = sessions.flatMap { session ->
                session.exercises.flatMap { ex ->
                    val exercise = ex.exercise.toModel()
                    ex.sets.filter { it.completedAt != null && it.setType != SetType.WARMUP }.map { exercise }
                }
            }
            MuscleBalance.weekly(sets, goal)
        }.flowOn(Dispatchers.Default)
}

/** [KnownLifts.best] of every lift logged for reps with a weight, by exercise id. */
internal suspend fun WorkoutDao.knownLifts(now: Instant): Map<String, LiftResult> =
    getLatestLifts(KnownLifts.RECENT.inWholeMilliseconds).filter { it.exerciseId !in TIMED_EXERCISE_IDS }
        .groupBy { it.exerciseId }
        .mapNotNull { (exerciseId, rows) ->
            val sets = rows.mapNotNull { it.set.toLift() }.mapNotNull { set -> set.weightKg?.let { LiftResult(it, set.reps) } }
            KnownLifts.best(sets, rows.maxOf { it.startedAt }, now)?.let { exerciseId to it }
        }.toMap()

data class LoggedExerciseSummary(val exercise: Exercise, val lastDone: Instant, val sessionCount: Int)
