package com.viktorolsson.spotter.core.data.repository

import com.viktorolsson.spotter.core.data.db.SpotterDatabase
import com.viktorolsson.spotter.core.data.db.dao.PlanDao
import com.viktorolsson.spotter.core.data.db.entity.PlanDayEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanExerciseEntity
import com.viktorolsson.spotter.core.data.db.toModel
import com.viktorolsson.spotter.core.data.db.withTransaction
import com.viktorolsson.spotter.core.engine.timedHoldSeconds
import com.viktorolsson.spotter.core.model.ExperienceLevel
import com.viktorolsson.spotter.core.model.Plan
import com.viktorolsson.spotter.core.model.PlanDay
import com.viktorolsson.spotter.core.model.TIMED_EXERCISE_IDS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
class PlanRepository(
    private val db: SpotterDatabase,
    private val dao: PlanDao,
) {
    fun observeActivePlan(): Flow<Plan?> = dao.observeActivePlan().map { it?.toModel() }

    /** Any plan day, active plan or not (a scheduled workout can use another plan's day). */
    fun observeDay(planDayId: Long): Flow<PlanDay?> = dao.observeDay(planDayId).map { it?.toModel() }

    /** The day after the last one completed, wrapping around; the first day for a fresh plan. */
    fun observeNextDay(): Flow<PlanDay?> = observePlanAndNextDay().map { (_, next) -> next }

    /**
     * The active plan and its next day from one plan subscription, for screens that show
     * both (Today, Plan): the plan is read once per change instead of once per flow.
     */
    fun observePlanAndNextDay(): Flow<Pair<Plan?, PlanDay?>> = observeActivePlan().flatMapLatest { plan ->
        if (plan == null || plan.days.isEmpty()) return@flatMapLatest flowOf(plan to null)
        dao.observeLastCompletedDayId(plan.id).map { lastDayId ->
            val lastIndex = plan.days.indexOfFirst { it.id == lastDayId }
            plan to plan.days[(lastIndex + 1) % plan.days.size]
        }
    }

    /**
     * Plans made before holds were timed (version 0.9.0) prescribed the plank in reps,
     * e.g. 3 × 10–15. Moves those to seconds; does nothing once they're converted.
     */
    suspend fun convertHoldsToSeconds() {
        val seconds = timedHoldSeconds(ExperienceLevel.INTERMEDIATE)
        dao.convertHoldsToSeconds(TIMED_EXERCISE_IDS.toList(), seconds.first, seconds.last)
    }

    /** Saves a generated plan and makes it the only active one. Returns the new plan id. */
    suspend fun saveAsActive(plan: Plan): Long = db.withTransaction {
        dao.deactivateAll()
        val planId = dao.insertPlan(
            PlanEntity(name = plan.name, splitType = plan.splitType, goal = plan.goal, createdAt = plan.createdAt, isActive = true),
        )
        plan.days.forEach { day ->
            val dayId = dao.insertDay(PlanDayEntity(planId = planId, position = day.position, name = day.name))
            dao.insertExercises(
                day.exercises.map {
                    PlanExerciseEntity(
                        planDayId = dayId,
                        exerciseId = it.exercise.id,
                        position = it.position,
                        sets = it.sets,
                        repMin = it.repMin,
                        repMax = it.repMax,
                        targetRir = it.targetRir,
                        restSeconds = it.restSeconds,
                        progressionRule = it.progressionRule,
                        supersetGroup = it.supersetGroup,
                        startingWeightKg = it.startingWeightKg,
                        trainingMaxKg = it.trainingMaxKg,
                        cycleWeek = it.cycleWeek,
                        isWave = it.isWave,
                    )
                },
            )
        }
        planId
    }
}
