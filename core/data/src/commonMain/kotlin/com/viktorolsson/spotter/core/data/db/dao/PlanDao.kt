package com.viktorolsson.spotter.core.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.viktorolsson.spotter.core.data.db.entity.PlanDayEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanDayWithExercises
import com.viktorolsson.spotter.core.data.db.entity.PlanEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanExerciseEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanWithDays
import com.viktorolsson.spotter.core.data.db.entity.PlanExerciseWithExercise
import com.viktorolsson.spotter.core.data.db.entity.RowSyncId
import com.viktorolsson.spotter.core.model.PlanExercise
import kotlinx.coroutines.flow.Flow

@Dao
interface PlanDao {
    @Insert
    suspend fun insertPlan(plan: PlanEntity): Long

    @Insert
    suspend fun insertDay(day: PlanDayEntity): Long

    @Insert
    suspend fun insertExercises(exercises: List<PlanExerciseEntity>)

    /** Old plans are kept (history links to their days) but only one is active. */
    @Query("UPDATE plan SET isActive = 0 WHERE isActive = 1")
    suspend fun deactivateAll()

    @Transaction
    @Query("SELECT * FROM plan WHERE isActive = 1 ORDER BY createdAt DESC LIMIT 1")
    fun observeActivePlan(): Flow<PlanWithDays?>

    @Transaction
    @Query("SELECT * FROM plan_day WHERE id = :planDayId")
    suspend fun getDay(planDayId: Long): PlanDayWithExercises?

    @Transaction
    @Query("SELECT * FROM plan_day WHERE id = :planDayId")
    fun observeDay(planDayId: Long): Flow<PlanDayWithExercises?>

    @Transaction
    @Query("SELECT * FROM plan_exercise WHERE id = :planExerciseId")
    suspend fun getExercise(planExerciseId: Long): PlanExerciseWithExercise?

    @Query(
        """
        UPDATE plan_exercise SET exerciseId = :exerciseId, startingWeightKg = :startingWeightKg, repMin = :repMin,
            repMax = :repMax, trainingMaxKg = :trainingMaxKg, cycleWeek = :cycleWeek, isWave = :isWave
        WHERE id = :planExerciseId
        """,
    )
    suspend fun replaceExercise(
        planExerciseId: Long, exerciseId: String, startingWeightKg: Double?, repMin: Int, repMax: Int, trainingMaxKg: Double?, cycleWeek: Int,
        isWave: Boolean,
    )

    /** Puts a swap ([PlanExercise.swappedFor]) in the plan: future sessions use the new exercise. */
    suspend fun replaceExercise(swapped: PlanExercise) = with(swapped) {
        replaceExercise(id, exercise.id, startingWeightKg, repMin, repMax, trainingMaxKg, cycleWeek, isWave)
    }

    @Transaction
    @Query("SELECT * FROM plan WHERE isActive = 1 ORDER BY createdAt DESC LIMIT 1")
    suspend fun getActivePlan(): PlanWithDays?

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM plan_exercise WHERE planDayId = :planDayId")
    suspend fun nextExercisePosition(planDayId: Long): Int

    /** Moves a 5/3/1 or Strength lift on, but only from [fromWeek]: an edit made meanwhile (the website) wins. */
    @Query("UPDATE plan_exercise SET trainingMaxKg = :trainingMaxKg, cycleWeek = :cycleWeek WHERE id = :planExerciseId AND cycleWeek = :fromWeek AND trainingMaxKg IS NOT NULL")
    suspend fun advanceCycle(planExerciseId: Long, fromWeek: Int, trainingMaxKg: Double, cycleWeek: Int)

    @Query("UPDATE plan_exercise SET sets = sets + 1 WHERE id IN (:planExerciseIds)")
    suspend fun addOneSet(planExerciseIds: List<Long>)

    @Query("UPDATE plan_exercise SET sets = :sets, repMin = :repMin, repMax = :repMax WHERE id = :planExerciseId")
    suspend fun setRepRange(planExerciseId: Long, sets: Int, repMin: Int, repMax: Int)

    @Query("SELECT id, syncId FROM plan_day WHERE id IN (:ids)")
    suspend fun daySyncIds(ids: List<Long>): List<RowSyncId>

    @Query("SELECT id, syncId FROM plan_day WHERE syncId IN (:syncIds)")
    suspend fun dayIds(syncIds: List<String>): List<RowSyncId>

    @Query("SELECT id, syncId FROM plan_exercise WHERE id IN (:ids)")
    suspend fun exerciseSyncIds(ids: List<Long>): List<RowSyncId>

    @Query("SELECT id, syncId FROM plan_exercise WHERE syncId IN (:syncIds)")
    suspend fun exerciseIds(syncIds: List<String>): List<RowSyncId>

    /** Holds still prescribed in reps (shorter than [repMin] seconds) get the range in seconds. */
    @Query("UPDATE plan_exercise SET repMin = :repMin, repMax = :repMax WHERE exerciseId IN (:exerciseIds) AND repMax < :repMin")
    suspend fun convertHoldsToSeconds(exerciseIds: List<String>, repMin: Int, repMax: Int)

    /** The plan day of the most recently finished workout in [planId], if any. */
    @Query(
        """
        SELECT ws.planDayId FROM workout_session ws
        JOIN plan_day pd ON pd.id = ws.planDayId
        WHERE pd.planId = :planId AND ws.endedAt IS NOT NULL
        ORDER BY ws.startedAt DESC LIMIT 1
        """,
    )
    fun observeLastCompletedDayId(planId: Long): Flow<Long?>
}
