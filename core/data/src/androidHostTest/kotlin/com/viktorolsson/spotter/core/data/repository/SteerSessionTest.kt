package com.viktorolsson.spotter.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.viktorolsson.spotter.core.data.db.SpotterDatabase
import com.viktorolsson.spotter.core.data.db.toModel
import com.viktorolsson.spotter.core.data.seed.SeedExercise
import com.viktorolsson.spotter.core.data.seed.parseExerciseSeed
import com.viktorolsson.spotter.core.data.testDatabase
import com.viktorolsson.spotter.core.engine.SetTarget
import com.viktorolsson.spotter.core.model.Goal
import com.viktorolsson.spotter.core.model.Plan
import com.viktorolsson.spotter.core.model.PlanDay
import com.viktorolsson.spotter.core.model.PlanExercise
import com.viktorolsson.spotter.core.model.PreviousSet
import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SessionExercise
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.SetType
import com.viktorolsson.spotter.core.model.SplitType
import com.viktorolsson.spotter.core.model.WorkoutSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Instant

/** "Make it easier" while a planned workout is running, and the preview of each choice. */
@RunWith(AndroidJUnit4::class)
class SteerSessionTest {
    private lateinit var db: SpotterDatabase
    private lateinit var plans: PlanRepository
    private lateinit var workouts: WorkoutRepository
    private val clock = MutableClock(Instant.parse("2026-12-28T10:00:00Z"))

    /** Pull-ups, then bench 3 × 8 at 80 kg and rows 3 × 8 at 60 kg. */
    @Before
    fun setUp() = runTest {
        db = testDatabase()
        val seed = parseExerciseSeed(File("catalog/exercises.json").readText())
        db.exerciseDao().upsertAll(seed.exercises.map(SeedExercise::toEntity))
        plans = PlanRepository(db, db.planDao())
        workouts = WorkoutRepository(db, db.workoutDao(), db.planDao(), db.exerciseDao(), testPreferences(db), clock)
        suspend fun ex(id: String, position: Int, startKg: Double?) = PlanExercise(
            0, db.exerciseDao().getById(id)!!.toModel(), position, 3, 8, 12, 1, 120, ProgressionRule.DOUBLE_PROGRESSION, null, startKg,
        )
        val day = listOf(ex("pull-up", 0, null), ex(BENCH, 1, 80.0), ex(ROW, 2, 60.0))
        plans.saveAsActive(Plan(0, "Test", SplitType.FULL_BODY, Goal.HYPERTROPHY, clock.now(), listOf(PlanDay(0, 0, "Full", day))))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun start(steer: SessionSteer? = null) = workouts.startPlannedWorkout(plans.observeNextDay().first()!!.id, steer = steer)
    private suspend fun finish(id: Long) {
        session(id).exercises.flatMap { it.sets }.filterNot { it.isCompleted }.forEach { workouts.toggleSetCompleted(it.id) }
        workouts.finishWorkout(id)
        clock.advanceSeconds(86_400)
    }
    private suspend fun session(id: Long): WorkoutSession = workouts.getSession(id)!!
    private suspend fun exercise(id: Long, exerciseId: String): SessionExercise = session(id).exercises.first { it.exercise.id == exerciseId }
    private fun SessionExercise.values() = sets.map { it.weightKg to it.reps }

    @Test
    fun tickedSetsAndWarmUpsStayWhileTheRestGetEasier() = runTest {
        val id = start()
        workouts.addWarmUpSet(exercise(id, BENCH).id, extended = false)
        val before = exercise(id, BENCH)
        workouts.toggleSetCompleted(before.sets[1].id)

        workouts.steerSession(id, SessionSteer.WEIGHT_AND_SETS)

        val bench = exercise(id, BENCH)
        assertTrue(session(id).isLighter)
        assertEquals(before.sets[0], bench.sets[0])
        assertEquals(SetType.WARMUP, bench.sets[0].setType)
        assertEquals(listOf(80.0 to 8, 70.0 to 8), bench.values().drop(1)) // one ticked, one of the two left
        assertEquals(listOf(0, 1, 2), bench.sets.map { it.position })
        assertEquals(ProgressionReason.DELOAD, bench.progressionReason)
        assertEquals(List(2) { 52.5 to 8 }, exercise(id, ROW).values())
    }

    @Test
    fun choicesDoNotAddUpAndAsPlannedBringsThePlanBack() = runTest {
        val id = start(SessionSteer.WEIGHT_AND_SETS)
        val planned = List(3) { 80.0 to 8 }

        workouts.steerSession(id, SessionSteer.WEIGHT)
        assertEquals(List(3) { 70.0 to 8 }, exercise(id, BENCH).values())
        workouts.steerSession(id, SessionSteer.REPS)
        assertEquals(List(3) { 80.0 to 6 }, exercise(id, BENCH).values())

        workouts.steerSession(id, SessionSteer.AS_PLANNED)
        assertEquals(planned, exercise(id, BENCH).values())
        assertEquals(ProgressionReason.CALIBRATION, exercise(id, BENCH).progressionReason)
        assertFalse(session(id).isLighter)
    }

    @Test
    fun anExerciseTheChoiceDoesNotTouchKeepsItsNote() = runTest {
        val pullUps = exercise(start(SessionSteer.WEIGHT), "pull-up")
        assertEquals(List(3) { null to 8 }, pullUps.values())
        assertEquals(ProgressionReason.FIRST_TIME, pullUps.progressionReason)
    }

    @Test
    fun aDoneExerciseIsLeftAlone() = runTest {
        val id = start()
        exercise(id, BENCH).sets.forEach { workouts.toggleSetCompleted(it.id) }
        val done = exercise(id, BENCH)
        workouts.steerSession(id, SessionSteer.WEIGHT_AND_SETS)
        assertEquals(done, exercise(id, BENCH))
    }

    /** Swapping halfway leaves the ticked set on the old exercise: steering must not give it its sets back. */
    @Test
    fun addedAndSwappedExercisesKeepTheirSets() = runTest {
        val id = start()
        workouts.addExercises(id, listOf("pec-deck"))
        workouts.toggleSetCompleted(exercise(id, BENCH).sets[0].id)
        workouts.swapExercise(exercise(id, BENCH).id, "dumbbell-bench-press", replaceInPlan = false)
        workouts.swapExercise(exercise(id, ROW).id, "seated-cable-row", replaceInPlan = false)
        val before = session(id).exercises.drop(1)

        workouts.steerSession(id, SessionSteer.WEIGHT_AND_SETS)

        assertEquals(before, session(id).exercises.drop(1))
        assertEquals(2, exercise(id, "pull-up").sets.size)
    }

    @Test
    fun aFinishedWorkoutIsNotChanged() = runTest {
        val id = start()
        exercise(id, BENCH).sets.forEach { workouts.toggleSetCompleted(it.id) }
        workouts.finishWorkout(id)
        val finished = session(id)
        workouts.steerSession(id, SessionSteer.WEIGHT)
        assertEquals(finished, session(id))
    }

    @Test
    fun thePreviewShowsTheFirstWeightedExerciseUnderEachChoice() = runTest {
        val preview = workouts.steerPreview(plans.observeNextDay().first()!!.id)!!
        assertEquals(BENCH, preview.exercise.id)
        assertEquals(List(3) { SetTarget(80.0, 8) }, preview.sets[SessionSteer.AS_PLANNED])
        assertEquals(List(2) { SetTarget(70.0, 8) }, preview.sets[SessionSteer.WEIGHT_AND_SETS])

        assertEquals(preview, workouts.steerPreviewForSession(start(SessionSteer.REPS)))
    }

    /** Easier sets already done keep the session lighter, so the next targets still come from the plan. */
    @Test
    fun easierSetsAlreadyDoneKeepItALighterSession() = runTest {
        val id = start(SessionSteer.WEIGHT)
        exercise(id, BENCH).sets.forEach { workouts.toggleSetCompleted(it.id) }

        workouts.steerSession(id, SessionSteer.AS_PLANNED)

        assertEquals(List(3) { 60.0 to 8 }, exercise(id, ROW).values())
        assertTrue(session(id).isLighter)
        workouts.finishWorkout(id)
        assertEquals(80.0, exercise(start(), BENCH).sets.first().weightKg!!, 0.0)
    }

    @Test
    fun easierSetsDoneBeforeASwapKeepItALighterSessionToo() = runTest {
        val id = start(SessionSteer.WEIGHT)
        workouts.toggleSetCompleted(exercise(id, BENCH).sets[0].id)
        workouts.swapExercise(exercise(id, BENCH).id, "dumbbell-bench-press", replaceInPlan = false)
        workouts.steerSession(id, SessionSteer.AS_PLANNED)
        assertTrue(session(id).isLighter)
    }

    @Test
    fun setsDoneAsPlannedDoNotKeepAMistakenChoice() = runTest {
        val id = start()
        workouts.toggleSetCompleted(exercise(id, BENCH).sets[0].id)
        workouts.steerSession(id, SessionSteer.WEIGHT)
        workouts.steerSession(id, SessionSteer.AS_PLANNED)
        assertFalse(session(id).isLighter)
        assertEquals(List(3) { 80.0 to 8 }, exercise(id, BENCH).values())
        assertEquals(ProgressionReason.CALIBRATION, exercise(id, BENCH).progressionReason)
    }

    @Test
    fun aChoiceThatChangesNothingIsANormalSession() = runTest {
        val id = start()
        listOf(BENCH, ROW).forEach { lift -> exercise(id, lift).sets.forEach { workouts.toggleSetCompleted(it.id) } }
        workouts.steerSession(id, SessionSteer.WEIGHT) // only the pull-ups are left, with no weight to take off
        assertFalse(session(id).isLighter)
    }

    /** The example is a lift the choice will change, not one that's done. */
    @Test
    fun thePreviewDuringAWorkoutSkipsDoneAndSwappedExercises() = runTest {
        val id = start()
        exercise(id, BENCH).sets.forEach { workouts.toggleSetCompleted(it.id) }
        assertEquals(ROW, workouts.steerPreviewForSession(id)!!.exercise.id)
        workouts.swapExercise(exercise(id, ROW).id, "seated-cable-row", replaceInPlan = false)
        assertEquals("pull-up", workouts.steerPreviewForSession(id)!!.exercise.id)
    }

    @Test
    fun easierSetsAreNeverHeavierThanTheOnesJustDone() = runTest {
        val id = start()
        exercise(id, BENCH).sets[0].let { workouts.setSetWeight(it.id, 60.0); workouts.toggleSetCompleted(it.id) }

        workouts.steerSession(id, SessionSteer.WEIGHT)
        assertEquals(List(3) { 60.0 to 8 }, exercise(id, BENCH).values())
        workouts.steerSession(id, SessionSteer.REPS)
        assertEquals(listOf(60.0 to 8, 60.0 to 6, 60.0 to 6), exercise(id, BENCH).values())
        workouts.steerSession(id, SessionSteer.AS_PLANNED)
        assertEquals(listOf(60.0 to 8, 80.0 to 8, 80.0 to 8), exercise(id, BENCH).values())
    }

    /** The plan has no weight for pull-ups: what was typed stays, and what was lifted is what gets easier. */
    @Test
    fun aWeightYouPickedYourselfIsNotBlanked() = runTest {
        val id = start()
        exercise(id, "pull-up").sets.forEach { workouts.setSetWeight(it.id, 10.0) }
        workouts.steerSession(id, SessionSteer.SETS)
        assertEquals(List(2) { 10.0 to 8 }, exercise(id, "pull-up").values())
        workouts.steerSession(id, SessionSteer.AS_PLANNED)
        assertEquals(List(3) { 10.0 to 8 }, exercise(id, "pull-up").values())

        workouts.toggleSetCompleted(exercise(id, "pull-up").sets[0].id)
        workouts.steerSession(id, SessionSteer.WEIGHT)
        assertEquals(listOf(10.0 to 8, 7.5 to 8, 7.5 to 8), exercise(id, "pull-up").values())
        workouts.steerSession(id, SessionSteer.REPS)
        assertEquals(listOf(10.0 to 8, 10.0 to 6, 10.0 to 6), exercise(id, "pull-up").values())
    }

    @Test
    fun aLiftDoneInFullBeforeTheChoiceStillProgresses() = runTest {
        val id = start()
        exercise(id, BENCH).sets.forEach { workouts.toggleSetCompleted(it.id) }
        workouts.steerSession(id, SessionSteer.SETS)
        finish(id)

        val next = start()
        assertEquals(List(3) { 80.0 to 9 }, exercise(next, BENCH).values())
        assertEquals(List(3) { 60.0 to 8 }, exercise(next, ROW).values()) // eased, so it doesn't count
    }

    @Test
    fun repeatingOrAddingSkipsALighterSession() = runTest {
        val normal = start()
        finish(normal)
        finish(start(SessionSteer.WEIGHT_AND_SETS))

        val repeat = workouts.repeatWorkout(normal)
        assertEquals(List(3) { 80.0 to 8 }, exercise(repeat, BENCH).values())
        assertEquals(List(3) { PreviousSet(80.0, 8) }, workouts.previousSetsFor(setOf(BENCH)).getValue(BENCH))
    }

    @Test
    fun swappingBackKeepsTheWorkoutEasier() = runTest {
        val id = start(SessionSteer.WEIGHT_AND_SETS)
        val easier = exercise(id, BENCH).values()
        workouts.swapExercise(exercise(id, BENCH).id, "dumbbell-bench-press", replaceInPlan = false)
        workouts.swapExercise(exercise(id, "dumbbell-bench-press").id, BENCH, replaceInPlan = false)
        assertEquals(easier, exercise(id, BENCH).values())
    }

    @Test
    fun aLiftOnlyDoneLighterStartsFromThat() = runTest {
        finish(start(SessionSteer.WEIGHT_AND_SETS))
        assertEquals(List(2) { PreviousSet(70.0, 8) }, workouts.previousSetsFor(setOf(BENCH)).getValue(BENCH))
    }

    @Test
    fun aFreeWorkoutHasNothingToPreview() = runTest {
        assertNull(workouts.steerPreviewForSession(workouts.startEmptyWorkout()))
    }

    private companion object {
        const val BENCH = "barbell-bench-press"
        const val ROW = "barbell-row"
    }
}
