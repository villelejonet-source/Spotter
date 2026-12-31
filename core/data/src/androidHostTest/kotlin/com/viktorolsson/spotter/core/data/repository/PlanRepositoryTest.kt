package com.viktorolsson.spotter.core.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.viktorolsson.spotter.core.data.db.SpotterDatabase
import com.viktorolsson.spotter.core.data.db.toModel
import com.viktorolsson.spotter.core.data.seed.SeedExercise
import com.viktorolsson.spotter.core.data.seed.parseExerciseSeed
import com.viktorolsson.spotter.core.data.testDatabase
import com.viktorolsson.spotter.core.engine.LiftResult
import com.viktorolsson.spotter.core.engine.PlanGenerator
import com.viktorolsson.spotter.core.engine.PlanInput
import com.viktorolsson.spotter.core.model.BodyArea
import com.viktorolsson.spotter.core.model.Equipment
import com.viktorolsson.spotter.core.model.ExperienceLevel
import com.viktorolsson.spotter.core.model.Goal
import com.viktorolsson.spotter.core.model.Plan
import com.viktorolsson.spotter.core.model.PlanDay
import com.viktorolsson.spotter.core.model.PlanExercise
import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SetType
import com.viktorolsson.spotter.core.model.WorkoutSet
import com.viktorolsson.spotter.core.model.Sex
import com.viktorolsson.spotter.core.model.SplitType
import com.viktorolsson.spotter.core.model.UserProfile
import com.viktorolsson.spotter.core.model.WeightUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Instant

@RunWith(AndroidJUnit4::class)
class PlanRepositoryTest {
    private lateinit var db: SpotterDatabase
    private lateinit var plans: PlanRepository
    private lateinit var workouts: WorkoutRepository
    private lateinit var profiles: UserProfileRepository
    private val clock = MutableClock(Instant.parse("2026-10-03T10:00:00Z"))

    private val profile = UserProfile(
        sex = Sex.FEMALE, heightCm = 168.0, birthDate = LocalDate(1998, 1, 1), bodyWeightKg = 62.0,
        units = WeightUnit.KG, experience = ExperienceLevel.INTERMEDIATE, goal = Goal.HYPERTROPHY,
        daysPerWeek = 4, sessionLengthMinutes = 60, equipment = Equipment.entries.toSet(),
        focusAreas = setOf(BodyArea.GLUTES), limitations = emptySet(),
    )

    @Before
    fun setUp() = runTest {
        db = testDatabase()
        val seed = parseExerciseSeed(File("catalog/exercises.json").readText())
        db.exerciseDao().upsertAll(seed.exercises.map(SeedExercise::toEntity))
        plans = PlanRepository(db, db.planDao())
        workouts = WorkoutRepository(db, db.workoutDao(), db.planDao(), db.exerciseDao(), testPreferences(db), clock)
        profiles = UserProfileRepository(db.userProfileDao())
    }

    @After
    fun tearDown() = db.close()

    private suspend fun generatedPlan(p: UserProfile = profile): Plan {
        val library = db.exerciseDao().observeAll().first().map { it.toModel() }
        return PlanGenerator().generate(PlanInput(p, library, LocalDate(2026, 10, 3), clock.now())).plan
    }

    private suspend fun completeWorkout(sessionId: Long) {
        workouts.getSession(sessionId)!!.exercises.flatMap { it.sets }.forEach { workouts.toggleSetCompleted(it.id) }
        clock.advanceSeconds(3600)
        workouts.finishWorkout(sessionId)
        clock.advanceSeconds(86_400)
    }

    @Test
    fun savedPlanRoundTripsExactly() = runTest {
        val generated = generatedPlan()
        plans.saveAsActive(generated)
        val saved = plans.observeActivePlan().first()!!
        fun Plan.shape() = days.map { d ->
            d.name to d.exercises.map { listOf(it.exercise.id, it.sets, it.repMin, it.repMax, it.targetRir, it.restSeconds, it.progressionRule, it.supersetGroup, it.startingWeightKg) }
        }
        assertEquals(generated.shape(), saved.shape())
        assertEquals(generated.splitType, saved.splitType)
    }

    @Test
    fun onlyTheNewestPlanIsActive() = runTest {
        plans.saveAsActive(generatedPlan())
        plans.saveAsActive(generatedPlan(profile.copy(daysPerWeek = 3)))
        assertEquals(3, plans.observeActivePlan().first()!!.days.size)
    }

    @Test
    fun nextDayRotatesThroughThePlanAndWraps() = runTest {
        plans.saveAsActive(generatedPlan())
        val order = mutableListOf<String>()
        repeat(5) {
            val day = plans.observeNextDay().first()!!
            order += day.name
            completeWorkout(workouts.startPlannedWorkout(day.id))
        }
        assertEquals(listOf("Upper A", "Lower A", "Upper B", "Lower B", "Upper A"), order)
    }

    @Test
    fun plannedWorkoutUsesCalibrationFirstThenHistory() = runTest {
        plans.saveAsActive(generatedPlan())
        val day = plans.observeNextDay().first()!!
        val bench = day.exercises.first()
        assertNotNull(bench.startingWeightKg)

        val first = workouts.getSession(workouts.startPlannedWorkout(day.id))!!
        assertEquals("Upper A", first.planDayName)
        val firstBench = first.exercises.first()
        assertEquals(bench.sets, firstBench.sets.size)
        assertTrue(firstBench.sets.all { it.weightKg == bench.startingWeightKg && it.reps == bench.repMin })
        assertEquals(bench.restSeconds, firstBench.restSeconds)
        assertEquals(bench.repMax, firstBench.target!!.repMax)

        assertEquals(ProgressionReason.CALIBRATION, firstBench.progressionReason)

        // Log heavier than calibration, finish, and the next Upper A builds on what was lifted:
        // same weight, one more rep per set (double progression, range 6–12).
        firstBench.sets.forEach { workouts.updateSetValues(it.id, 30.0, 10, null) }
        completeWorkout(first.id)
        val secondSession = workouts.getSession(workouts.startPlannedWorkout(day.id))!!
        val second = secondSession.exercises.first()
        assertEquals(ProgressionReason.ADD_REPS, second.progressionReason)
        assertTrue(second.sets.all { it.weightKg == 30.0 && it.reps == 11 })

        // Every set at the top of the range → +2.5 kg and back to the bottom.
        second.sets.forEach { workouts.updateSetValues(it.id, 30.0, bench.repMax, null) }
        completeWorkout(secondSession.id)
        val third = workouts.getSession(workouts.startPlannedWorkout(day.id))!!.exercises.first()
        assertEquals(ProgressionReason.INCREASE_WEIGHT, third.progressionReason)
        assertTrue(third.sets.all { it.weightKg == 32.5 && it.reps == bench.repMin })
    }

    /** One prescription of an exercise in the plan. */
    private suspend fun lift(id: String, sets: Int, reps: IntRange, rule: ProgressionRule, startKg: Double?) = PlanExercise(
        0, db.exerciseDao().getById(id)!!.toModel(), 0, sets, reps.first, reps.last, 1, 120, rule, null, startKg,
    )

    /** A plan with one exercise a day. */
    private suspend fun saveDays(vararg lifts: PlanExercise) = plans.saveAsActive(
        Plan(0, "Test", SplitType.FULL_BODY, Goal.HYPERTROPHY, clock.now(), lifts.mapIndexed { i, lift -> PlanDay(0, i, "Day $i", listOf(lift)) }),
    )

    /** Does the next plan day as planned; returns the weight and reps it asked for on each set. */
    private suspend fun doNextDay(): List<Pair<Double?, Int?>> {
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        val planned = workouts.getSession(id)!!.exercises.single().sets.map { it.weightKg to it.reps }
        completeWorkout(id)
        return planned
    }

    @Test
    fun aLiftOnTwoDaysWithDifferentTargetsProgressesOnEach() = runTest {
        saveDays(
            lift("barbell-bench-press", 3, 5..8, ProgressionRule.DOUBLE_PROGRESSION, 80.0),
            lift("barbell-bench-press", 4, 3..6, ProgressionRule.LINEAR, 80.0),
        )
        val light = mutableListOf<List<Pair<Double?, Int?>>>()
        val heavy = mutableListOf<List<Pair<Double?, Int?>>>()
        repeat(3) {
            light += doNextDay()
            heavy += doNextDay()
        }
        assertEquals(listOf(5, 6, 7).map { reps -> List(3) { 80.0 to reps } }, light)
        assertEquals(listOf(80.0, 82.5, 85.0).map { kg -> List(4) { kg to 4 } }, heavy)
    }

    @Test
    fun aLiftOnTwoDaysWithTheSameTargetsProgressesEverySession() = runTest {
        val squat = lift("back-squat", 3, 5..5, ProgressionRule.LINEAR, 60.0)
        saveDays(squat, squat)
        assertEquals(listOf(60.0, 65.0, 70.0, 75.0).map { kg -> List(3) { kg to 5 } }, List(4) { doNextDay() })
    }

    @Test
    fun aNewProgramContinuesFromTheWeightsOfTheOldOne() = runTest {
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 50.0))
        doNextDay()
        // The new plan guesses 30 kg; 50 × 8 (a 1RM of 63.3 kg) says 52.5 for 5 reps with one left.
        saveDays(lift("barbell-bench-press", 3, 5..8, ProgressionRule.DOUBLE_PROGRESSION, 30.0))
        assertEquals(List(3) { 52.5 to 5 }, doNextDay())
        assertEquals(List(3) { 52.5 to 6 }, doNextDay())
    }

    @Test
    fun knownLiftsAreTheBestRecentSetWhateverTheProgram() = runTest {
        val history = HistoryRepository(db.workoutDao(), clock)
        assertTrue(history.knownLifts().isEmpty())
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 60.0))
        doNextDay()
        clock.advanceSeconds(200 * 86_400L)
        saveDays(lift("barbell-bench-press", 3, 5..5, ProgressionRule.LINEAR, 50.0))
        val easier = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        workouts.getSession(easier)!!.exercises.single().sets.forEach { workouts.updateSetValues(it.id, 50.0, 5, null) }
        completeWorkout(easier)
        // The heavier sets are too long ago to say what the lifter can do now.
        assertEquals(LiftResult(50.0, 5), history.knownLifts().getValue("barbell-bench-press"))
        // After a long break the last numbers still count, a little lighter.
        clock.advanceSeconds(200 * 86_400L)
        assertEquals(45.0, history.knownLifts().getValue("barbell-bench-press").weightKg, 0.001)
        // Back on the first program, that counts and not the old 60 kg: 45 × 5 is a 1RM of 52.5 kg.
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 30.0))
        assertEquals(List(3) { 40.0 to 8 }, doNextDay())
    }

    @Test
    fun theFirstWeightOfANewLiftCarriesToItsOtherSets() = runTest {
        saveDays(lift("dumbbell-lateral-raise", 3, 10..15, ProgressionRule.DOUBLE_PROGRESSION, null))
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        suspend fun sets() = workouts.getSession(id)!!.exercises.single().sets
        assertEquals(List(3) { null to 10 }, sets().map { it.weightKg to it.reps })

        workouts.setSetWeight(sets()[0].id, 8.0)
        workouts.setSetReps(sets()[0].id, 12)
        workouts.toggleSetCompleted(sets()[0].id)
        // The weight was missing and follows; the planned reps stay.
        assertEquals(listOf(8.0 to 12, 8.0 to 10, 8.0 to 10), sets().map { it.weightKg to it.reps })
    }

    @Test
    fun aWarmUpWeightDoesNotCarryToTheWorkingSets() = runTest {
        saveDays(lift("dumbbell-lateral-raise", 3, 10..15, ProgressionRule.DOUBLE_PROGRESSION, null))
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        suspend fun sets() = workouts.getSession(id)!!.exercises.single().sets
        workouts.setSetType(sets()[0].id, SetType.WARMUP)
        workouts.setSetWeight(sets()[0].id, 4.0)
        workouts.toggleSetCompleted(sets()[0].id)
        assertEquals(listOf(4.0, null, null), sets().map { it.weightKg })
    }

    @Test
    fun swapForThisSessionConvertsTheWeightAndKeepsTheLink() = runTest {
        plans.saveAsActive(generatedPlan())
        val day = plans.observeNextDay().first()!!
        val session = workouts.getSession(workouts.startPlannedWorkout(day.id))!!
        val bench = session.exercises.first()
        assertEquals("barbell-bench-press", bench.exercise.id)
        bench.sets.forEach { workouts.updateSetValues(it.id, 100.0, 8, null) }

        workouts.swapExercise(bench.id, "dumbbell-bench-press", replaceInPlan = false)
        val swapped = workouts.getSession(session.id)!!.exercises.first()
        assertEquals("dumbbell-bench-press", swapped.exercise.id)
        assertEquals("Barbell Bench Press", swapped.substitutedFromName)
        assertEquals(bench.target, swapped.target)
        assertTrue(swapped.sets.all { it.weightKg == 40.0 && it.reps == 8 })
        // The plan is untouched.
        assertEquals("barbell-bench-press", plans.observeActivePlan().first()!!.days[0].exercises[0].exercise.id)

        // Swapping back clears the substitution.
        workouts.swapExercise(swapped.id, "barbell-bench-press", replaceInPlan = false)
        assertEquals(null, workouts.getSession(session.id)!!.exercises.first().substitutedFromName)
    }

    @Test
    fun swapMidExerciseKeepsDoneSetsWithTheOriginal() = runTest {
        plans.saveAsActive(generatedPlan())
        val session = workouts.getSession(workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id))!!
        val bench = session.exercises.first()
        workouts.updateSetValues(bench.sets[0].id, 100.0, 8, null)
        workouts.toggleSetCompleted(bench.sets[0].id)

        workouts.swapExercise(bench.id, "machine-chest-press", replaceInPlan = true)
        val exercises = workouts.getSession(session.id)!!.exercises
        assertEquals(listOf("barbell-bench-press", "machine-chest-press"), exercises.take(2).map { it.exercise.id })
        assertEquals(1, exercises[0].sets.size)
        assertTrue(exercises[0].sets.single().isCompleted)
        assertEquals(bench.sets.size - 1, exercises[1].sets.size)
        assertTrue(exercises[1].sets.none { it.isCompleted })
        assertEquals((0 until exercises.size).toList(), exercises.map { it.position })
        // Replace in plan: future Upper A sessions use the machine press.
        assertEquals("machine-chest-press", plans.observeActivePlan().first()!!.days[0].exercises[0].exercise.id)
    }

    /** Starts the next day, whose only exercise gets a warm-up set, and swaps it for [to]; returns its sets. */
    private suspend fun swapWithAWarmUp(to: String): List<WorkoutSet> {
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        val exercise = workouts.getSession(id)!!.exercises.single()
        assertTrue(workouts.addWarmUpSet(exercise.id, extended = false))
        workouts.swapExercise(exercise.id, to, replaceInPlan = true)
        return workouts.getSession(id)!!.exercises.single().sets
    }

    @Test
    fun swappingAnExerciseWithWarmUpsConvertsTheWorkingWeight() = runTest {
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 100.0))
        val sets = swapWithAWarmUp("dumbbell-bench-press")
        assertEquals(listOf(SetType.WARMUP) + List(3) { SetType.WORKING }, sets.map { it.setType })
        assertEquals(listOf(20.0 to 5) + List(3) { 40.0 to 8 }, sets.map { it.weightKg to it.reps })
        assertEquals(40.0, plans.observeActivePlan().first()!!.days[0].exercises[0].startingWeightKg!!, 0.0)
    }

    @Test
    fun swappingToALiftYouHaveDoneKeepsItsWarmUpsLight() = runTest {
        saveDays(lift("dumbbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 30.0))
        doNextDay()
        clock.advanceSeconds(86_400)
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 100.0))
        assertEquals(listOf(14.0, 30.0, 30.0, 30.0), swapWithAWarmUp("dumbbell-bench-press").map { it.weightKg })
    }

    @Test
    fun aSwapKeepsTheLongerWarmUpRamp() = runTest {
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 100.0))
        val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
        val exercise = workouts.getSession(id)!!.exercises.single()
        workouts.addWarmUpSet(exercise.id, extended = true)
        workouts.swapExercise(exercise.id, "dumbbell-bench-press", replaceInPlan = false, extended = true)
        assertEquals(12.0 to 8, workouts.getSession(id)!!.exercises.single().sets.first().let { it.weightKg to it.reps })
    }

    @Test
    fun swappingToALiftWithoutAWeightDropsTheWarmUps() = runTest {
        saveDays(lift("barbell-bench-press", 3, 8..12, ProgressionRule.DOUBLE_PROGRESSION, 100.0))
        val sets = swapWithAWarmUp("push-up")
        assertEquals(List(3) { null to 8 }, sets.map { it.weightKg to it.reps })
        assertEquals(listOf(0, 1, 2), sets.map { it.position })
    }

    @Test
    fun swappingBetweenAHoldAndRepsStartsFromTheNewKindsRange() = runTest {
        suspend fun swap(to: String): Pair<List<Int?>, IntRange> {
            val id = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id)
            workouts.swapExercise(workouts.getSession(id)!!.exercises.single().id, to, replaceInPlan = true)
            val reps = workouts.getSession(id)!!.exercises.single().sets.map { it.reps }
            workouts.discardWorkout(id)
            return reps to plans.observeActivePlan().first()!!.days[0].exercises[0].let { it.repMin..it.repMax }
        }
        saveDays(lift("plank", 3, 45..60, ProgressionRule.DOUBLE_PROGRESSION, null))
        assertEquals(listOf(10, 10, 10) to 10..15, swap("dead-bug"))
        assertEquals(listOf(30, 30, 30) to 30..60, swap("plank"))
        assertEquals(listOf(30, 30, 30) to 30..60, swap("hollow-body-hold")) // both holds: nothing changes
    }

    @Test
    fun startingAPlannedWorkoutResumesOneInProgress() = runTest {
        plans.saveAsActive(generatedPlan())
        val day = plans.observeNextDay().first()!!
        val id = workouts.startPlannedWorkout(day.id)
        assertEquals(id, workouts.startPlannedWorkout(day.id))
        assertEquals(id, workouts.startEmptyWorkout())
    }

    @Test
    fun profileRoundTrips() = runTest {
        profiles.save(profile)
        assertEquals(profile, profiles.get())
    }
}
