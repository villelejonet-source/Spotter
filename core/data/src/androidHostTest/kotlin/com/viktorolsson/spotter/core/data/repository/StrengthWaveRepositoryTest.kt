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
import com.viktorolsson.spotter.core.model.Program
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SessionExercise
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.SplitType
import com.viktorolsson.spotter.core.model.program
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Instant

/** A Strength lift through its wave: each week's sets, and what finishing writes to the plan. */
@RunWith(AndroidJUnit4::class)
class StrengthWaveRepositoryTest {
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
            0, db.exerciseDao().getById("barbell-bench-press")!!.toModel(), 0, 4, 2, 8, null, 180, ProgressionRule.LINEAR, null, null,
            trainingMaxKg = 62.5, isWave = true,
        )
        plans.saveAsActive(Plan(0, "Strength", SplitType.UPPER_LOWER, Goal.STRENGTH, clock.now(), listOf(PlanDay(0, 0, "Upper A", listOf(bench)))))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun planBench() = plans.observeActivePlan().first()!!.days.single().exercises.single()

    /** Starts the day and does every set as planned, the + set (or without one, the last) for [reps]. */
    private suspend fun doBench(reps: Int? = null, readiness: Int? = null, steer: SessionSteer? = null): SessionExercise {
        val sessionId = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id, readiness, steer)
        val bench = workouts.getSession(sessionId)!!.exercises.single()
        val deciding = bench.sets.firstOrNull { it.isAmrap } ?: bench.sets.last()
        bench.sets.forEach { set ->
            if (set == deciding && reps != null) workouts.updateSetValues(set.id, set.weightKg, reps, null)
            workouts.toggleSetCompleted(set.id)
        }
        clock.advanceSeconds(3600)
        workouts.finishWorkout(sessionId)
        clock.advanceSeconds(86_400)
        return bench
    }

    private suspend fun cycle() = planBench().let { it.trainingMaxKg to it.cycleWeek }

    @Test
    fun aWaveMovesWeekByWeekAndEndsHeavier() = runTest {
        assertEquals(Program.STRENGTH, plans.observeActivePlan().first()!!.program())
        val ramp = doBench()
        assertEquals(1, ramp.cycleWeek)
        assertEquals(listOf(50.0 to 8, 55.0 to 6, 60.0 to 3), ramp.sets.map { it.weightKg to it.reps })
        assertEquals(List(5) { 55.0 to 5 }, doBench().sets.map { it.weightKg to it.reps })
        val heavy = doBench()
        assertEquals(listOf(52.5, 57.5, 62.5, 47.5), heavy.sets.map { it.weightKg })
        assertEquals(listOf(false, false, true, false), heavy.sets.map { it.isAmrap })
        assertEquals(List(3) { 37.5 }, doBench().sets.map { it.weightKg })
        assertEquals(65.0 to 1, cycle())
    }

    @Test
    fun oneMissRepeatsTheWeekAndTwoInARowLowerTheWeights() = runTest {
        doBench(reps = 1)
        assertEquals(62.5 to 1, cycle())
        doBench(reps = 1)
        assertEquals(55.0 to 1, cycle())
        // The first miss at the new weight is a first miss again.
        doBench(reps = 1)
        assertEquals(55.0 to 1, cycle())
        doBench(reps = 1)
        assertEquals(47.5 to 1, cycle())
    }

    @Test
    fun aMissOnARoughDayNeverCounts() = runTest {
        doBench(reps = 1, readiness = 1)
        doBench(reps = 1)
        assertEquals(62.5 to 1, cycle())
        doBench(reps = 1, readiness = 1)
        assertEquals(62.5 to 1, cycle())
    }

    @Test
    fun anEasierWorkoutOrADeloadWeekDoesNotUseUpTheWeek() = runTest {
        doBench(steer = SessionSteer.WEIGHT)
        assertEquals(62.5 to 1, cycle())
        prefs.setDeloadUntil(clock.todayIn(TimeZone.currentSystemDefault()))
        assertEquals(List(3) { 37.5 }, doBench().sets.map { it.weightKg })
        assertEquals(62.5 to 1, cycle())
    }

    @Test
    fun leavingStrengthContinuesFromItsWeights() = runTest {
        doBench()
        val plain = planBench().copy(id = 0, sets = 3, repMin = 8, repMax = 12, targetRir = 2, progressionRule = ProgressionRule.DOUBLE_PROGRESSION, trainingMaxKg = null, isWave = false)
        plans.saveAsActive(Plan(0, "Upper / Lower", SplitType.UPPER_LOWER, Goal.HYPERTROPHY, clock.now(), listOf(PlanDay(0, 0, "Upper A", listOf(plain)))))
        // 60 × 3 and 55 × 6 are both a 1RM of 66 kg: 47.5 kg for 8 reps with two left.
        assertEquals(List(3) { 47.5 to 8 }, doBench().sets.map { it.weightKg to it.reps })
    }
}
