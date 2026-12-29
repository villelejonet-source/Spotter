package com.viktorolsson.spotter.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.viktorolsson.spotter.core.data.db.SpotterDatabase
import com.viktorolsson.spotter.core.data.db.toModel
import com.viktorolsson.spotter.core.data.seed.SeedExercise
import com.viktorolsson.spotter.core.data.seed.parseExerciseSeed
import com.viktorolsson.spotter.core.data.testDatabase
import com.viktorolsson.spotter.core.model.Goal
import com.viktorolsson.spotter.core.model.Plan
import com.viktorolsson.spotter.core.model.PlanDay
import com.viktorolsson.spotter.core.model.PlanExercise
import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SessionExercise
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.SplitType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Instant

/** A 5/3/1 lift through a cycle: each week's loads, the AMRAP set, and what finishing writes to the plan. */
@RunWith(AndroidJUnit4::class)
class FiveThreeOneRepositoryTest {
    private lateinit var db: SpotterDatabase
    private lateinit var plans: PlanRepository
    private lateinit var workouts: WorkoutRepository
    private lateinit var prefs: UserPreferencesRepository
    private val clock = MutableClock(Instant.parse("2026-11-02T10:00:00Z"))

    @Before
    fun setUp() = runTest {
        db = testDatabase()
        val seed = parseExerciseSeed(File("catalog/exercises.json").readText())
        db.exerciseDao().upsertAll(seed.exercises.map(SeedExercise::toEntity))
        prefs = testPreferences(db)
        plans = PlanRepository(db, db.planDao())
        workouts = WorkoutRepository(db, db.workoutDao(), db.planDao(), db.exerciseDao(), prefs, clock)
        val bench = PlanExercise(
            0, db.exerciseDao().getById("barbell-bench-press")!!.toModel(), 0, 3, 5, 5, null, 180, ProgressionRule.LINEAR, null, null,
            trainingMaxKg = 100.0, cycleWeek = 1,
        )
        plans.saveAsActive(Plan(0, "5/3/1", SplitType.CUSTOM, Goal.STRENGTH, clock.now(), listOf(PlanDay(0, 0, "Bench day", listOf(bench)))))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun planBench() = plans.observeActivePlan().first()!!.days.single().exercises.single()

    /** Starts the bench day and does every set as planned, the AMRAP set for [amrapReps]. */
    private suspend fun doBench(amrapReps: Int? = null, steer: SessionSteer? = null): SessionExercise {
        val sessionId = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id, steer = steer)
        val bench = workouts.getSession(sessionId)!!.exercises.single()
        bench.sets.forEach { set ->
            if (set.isAmrap && amrapReps != null) workouts.updateSetValues(set.id, set.weightKg, amrapReps, null)
            workouts.toggleSetCompleted(set.id)
        }
        clock.advanceSeconds(3600)
        workouts.finishWorkout(sessionId)
        clock.advanceSeconds(86_400)
        return bench
    }

    @Test
    fun aCycleMovesWeekByWeekAndRaisesTheTrainingMax() = runTest {
        val week1 = doBench(amrapReps = 8)
        assertEquals(1, week1.cycleWeek)
        assertNull(week1.progressionReason)
        assertEquals(listOf(65.0, 75.0, 85.0), week1.sets.map { it.weightKg })
        assertEquals(listOf(false, false, true), week1.sets.map { it.isAmrap })
        assertEquals(2, planBench().cycleWeek)

        assertEquals(listOf(70.0, 80.0, 90.0), doBench(amrapReps = 5).sets.map { it.weightKg })
        assertEquals(listOf(75.0, 85.0, 95.0), doBench(amrapReps = 3).sets.map { it.weightKg })
        assertEquals(listOf(40.0, 50.0, 60.0), doBench().sets.map { it.weightKg })

        assertEquals(102.5, planBench().trainingMaxKg!!, 0.001)
        assertEquals(1, planBench().cycleWeek)
    }

    @Test
    fun anEasedSessionMakesThisWeekEasierWithoutUsingItUp() = runTest {
        val eased = doBench(steer = SessionSteer.WEIGHT)
        assertEquals(1, eased.cycleWeek)
        assertEquals(ProgressionReason.DELOAD, eased.progressionReason)
        assertEquals(listOf(57.5, 67.5, 75.0), eased.sets.map { it.weightKg })
        assertTrue(eased.sets.none { it.isAmrap })
        assertEquals(1, planBench().cycleWeek)
        assertEquals(100.0, planBench().trainingMaxKg!!, 0.001)
    }

    @Test
    fun goingBackToThePlanAfterEasedSetsDoesNotUseUpTheWeek() = runTest {
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id, steer = SessionSteer.WEIGHT)
        workouts.getSession(id)!!.exercises.single().sets.forEach { workouts.toggleSetCompleted(it.id) }
        workouts.steerSession(id, SessionSteer.AS_PLANNED)
        workouts.finishWorkout(id)
        assertEquals(1, planBench().cycleWeek)
    }

    @Test
    fun aDeloadWeekDoesTheDeloadLoadsWithoutUsingUpTheWeek() = runTest {
        prefs.setDeloadUntil(clock.todayIn(TimeZone.currentSystemDefault()))
        val lighter = doBench()
        assertEquals(listOf(40.0, 50.0, 60.0), lighter.sets.map { it.weightKg })
        assertEquals(1, planBench().cycleWeek)
        assertEquals(100.0, planBench().trainingMaxKg!!, 0.001)
    }

    @Test
    fun missingTheAmrapLowersTheTrainingMaxAndRepeatsTheWeek() = runTest {
        doBench(amrapReps = 3) // week 1 needs 5
        assertEquals(90.0, planBench().trainingMaxKg!!, 0.001)
        assertEquals(1, planBench().cycleWeek)
    }

    @Test
    fun skippingTheAmrapSetRepeatsTheWeek() = runTest {
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        workouts.toggleSetCompleted(workouts.getSession(id)!!.exercises.single().sets.first().id)
        workouts.finishWorkout(id)
        assertEquals(1, planBench().cycleWeek)
        assertEquals(100.0, planBench().trainingMaxKg!!, 0.001)
    }

    @Test
    fun aLiftDoneInFullBeforeTheRestWasEasedMovesOn() = runTest {
        val row = PlanExercise(0, db.exerciseDao().getById("barbell-row")!!.toModel(), 1, 3, 8, 12, 1, 120, ProgressionRule.DOUBLE_PROGRESSION, null, 60.0)
        val day = planBench().copy(id = 0)
        plans.saveAsActive(Plan(0, "5/3/1", SplitType.CUSTOM, Goal.STRENGTH, clock.now(), listOf(PlanDay(0, 0, "Bench day", listOf(day, row)))))
        val ordinary = workouts.startEmptyWorkout()
        workouts.addExercises(ordinary, listOf("barbell-bench-press"), defaultSetCount = 1)
        workouts.getSession(ordinary)!!.exercises.single().sets.single().let { workouts.setSetWeight(it.id, 50.0); workouts.setSetReps(it.id, 5); workouts.toggleSetCompleted(it.id) }
        workouts.finishWorkout(ordinary)
        clock.advanceSeconds(86_400)
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        workouts.getSession(id)!!.exercises.first().sets.forEach { workouts.toggleSetCompleted(it.id) }
        workouts.steerSession(id, SessionSteer.SETS)
        workouts.toggleSetCompleted(workouts.getSession(id)!!.exercises.last().sets.first().id)
        workouts.finishWorkout(id)
        assertTrue(workouts.getSession(id)!!.isLighter)
        assertEquals(2, plans.observeActivePlan().first()!!.days.single().exercises.first().cycleWeek)
        // Newer than an ordinary workout, so only counting as done in full makes it the last time.
        assertEquals(85.0, workouts.previousSetsFor(setOf("barbell-bench-press")).getValue("barbell-bench-press").last().weightKg!!, 0.001)
    }

    /** Swaps the bench for [to] before any set is done; returns the exercise in its place. */
    private suspend fun swap(sessionId: Long, to: String, replaceInPlan: Boolean): SessionExercise {
        workouts.swapExercise(workouts.getSession(sessionId)!!.exercises.single().id, to, replaceInPlan)
        return workouts.getSession(sessionId)!!.exercises.single()
    }

    @Test
    fun replacingTheLiftInThePlanConvertsItsTrainingMax() = runTest {
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        val swapped = swap(id, "dumbbell-bench-press", replaceInPlan = true)
        assertNull(swapped.cycleWeek)
        assertTrue(swapped.sets.none { it.isAmrap })
        assertEquals(40.0, planBench().trainingMaxKg!!, 0.001)
        workouts.discardWorkout(id)
        assertEquals(listOf(26.0, 30.0, 34.0), doBench(amrapReps = 5).sets.map { it.weightKg })
    }

    @Test
    fun replacingTheLiftWithOneThatCannotBeConvertedEndsItsCycle() = runTest {
        doBench(amrapReps = 5)
        swap(workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id), "push-up", replaceInPlan = true)
        assertNull(planBench().trainingMaxKg)
        assertEquals(1, planBench().cycleWeek)
    }

    @Test
    fun swappingBackBringsTheWeekBack() = runTest {
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        val before = workouts.getSession(id)!!.exercises.single()
        swap(id, "dumbbell-bench-press", replaceInPlan = false)
        val back = swap(id, "barbell-bench-press", replaceInPlan = false)
        fun SessionExercise.asked() = Triple(cycleWeek, substitutedFromName, sets.map { Triple(it.weightKg, it.reps, it.isAmrap) })
        assertEquals(before.asked(), back.asked())
    }
}
