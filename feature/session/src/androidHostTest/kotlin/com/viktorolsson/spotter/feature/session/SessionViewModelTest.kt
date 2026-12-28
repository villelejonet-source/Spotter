package com.viktorolsson.spotter.feature.session

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.viktorolsson.spotter.core.data.DataGraph
import com.viktorolsson.spotter.core.data.Failure
import com.viktorolsson.spotter.core.data.db.SpotterDatabase
import com.viktorolsson.spotter.core.data.sync.AppBuild
import com.viktorolsson.spotter.core.data.sync.SupabaseConfig
import com.viktorolsson.spotter.core.data.sync.SyncScheduler
import com.viktorolsson.spotter.core.model.EffortScale
import com.viktorolsson.spotter.core.model.Goal
import com.viktorolsson.spotter.core.model.Plan
import com.viktorolsson.spotter.core.model.PlanDay
import com.viktorolsson.spotter.core.model.PlanExercise
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.SplitType
import com.viktorolsson.spotter.core.model.PreviousSet
import com.viktorolsson.spotter.core.model.WorkoutSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.viktorolsson.spotter.core.engine.MobilityDrill
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Clock

/** The session screen's view model against a real (in-memory) database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SessionViewModelTest {
    private val main = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var graph: DataGraph
    private val warmUpTicks = WarmUpTicks()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        graph = testDataGraph(scope)
    }

    @After
    fun tearDown() {
        graph.database.close()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun TestScope.viewModel(sessionId: Long) = SessionViewModel(
        savedStateHandle = SavedStateHandle(mapOf("sessionId" to sessionId)),
        workoutRepository = graph.workouts,
        restTimerRepository = graph.restTimer,
        exerciseRepository = graph.exercises,
        profileRepository = graph.userProfiles,
        recommendationRepository = graph.recommendations,
        syncRepository = graph.sync,
        applicationScope = backgroundScope,
        preferencesRepository = graph.preferences,
        errors = graph.errors,
        warmUpTicks = warmUpTicks,
    )

    private suspend fun sets(sessionId: Long): List<WorkoutSet> =
        graph.workouts.getSession(sessionId)!!.exercises.single().sets

    /**
     * A typed weight used to be written together with the reps and effort the screen showed,
     * not the ones in the database, so it undid a value the screen hadn't caught up with yet
     * (the next set filled in by a tick, a copied set, a sync).
     */
    @Test
    fun theWarmUpFollowsTheSessionAndTicksToggle() = runTest(main) {
        graph.seeder.seedIfNeeded()
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("back-squat"))
        val vm = viewModel(id)
        val legs = vm.uiState.first { it.session?.exercises?.isNotEmpty() == true }.warmUp
        assertTrue(MobilityDrill.ANKLE_ROCK in legs)

        graph.workouts.addExercises(id, listOf("overhead-press", "lat-pulldown", "dumbbell-lateral-raise"))
        val mixed = vm.uiState.first { it.session?.exercises?.size == 4 }.warmUp
        assertTrue(MobilityDrill.WALL_SLIDE in mixed)

        vm.toggleDrill(MobilityDrill.WALL_SLIDE)
        runCurrent()
        assertEquals(setOf(MobilityDrill.WALL_SLIDE), vm.warmUpDone.value)
        vm.toggleDrill(MobilityDrill.WALL_SLIDE)
        runCurrent()
        assertTrue(vm.warmUpDone.value.isEmpty())
    }

    /** Minimizing the workout closes its screen; ticked drills used to go with it. */
    @Test
    fun tickedDrillsSurviveLeavingAndReopeningTheWorkout() = runTest(main) {
        graph.seeder.seedIfNeeded()
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("back-squat"))
        viewModel(id).toggleDrill(MobilityDrill.ANKLE_ROCK)

        val reopened = viewModel(id)
        assertEquals(setOf(MobilityDrill.ANKLE_ROCK), reopened.warmUpDone.value)

        // The next workout starts with nothing ticked.
        graph.workouts.discardWorkout(id)
        val next = graph.workouts.startEmptyWorkout()
        assertTrue(viewModel(next).warmUpDone.value.isEmpty())
    }

    @Test
    fun aTypedWeightKeepsRepsTheScreenHasNotShownYet() = runTest(main) {
        graph.seeder.seedIfNeeded()
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("barbell-bench-press"))
        val (first, second) = sets(id)
        val vm = viewModel(id)
        vm.uiState.first { it.session != null }
        // Nobody watches the screen for a while, so its copy of the session goes stale.
        advanceTimeBy(6_000)

        graph.workouts.updateSetValues(first.id, 80.0, 8, null)
        graph.workouts.toggleSetCompleted(first.id) // fills the next set with 80 kg × 8
        vm.updateSetField(second.id, SetField.WEIGHT, "85")
        vm.flushEdit().join()

        val after = sets(id)[1]
        assertEquals(85.0, after.weightKg!!, 0.0)
        assertEquals(8, after.reps)
    }

    /** "62,5" from a Swedish keyboard is 62.5 kg; "." on its own isn't a number yet and changes nothing. */
    @Test
    fun typedWeightsAcceptACommaAndIgnoreALonePoint() = runTest(main) {
        graph.seeder.seedIfNeeded()
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("barbell-bench-press"))
        val set = sets(id).first()
        val vm = viewModel(id)
        vm.uiState.first { it.session != null }

        vm.updateSetField(set.id, SetField.WEIGHT, "62,5")
        vm.flushEdit().join()
        assertEquals(62.5, sets(id).first().weightKg!!, 0.0)

        vm.updateSetField(set.id, SetField.WEIGHT, ".")
        vm.flushEdit().join()
        assertEquals(62.5, sets(id).first().weightKg!!, 0.0)

        vm.updateSetField(set.id, SetField.WEIGHT, "")
        vm.flushEdit().join()
        assertNull(sets(id).first().weightKg)
    }

    /** An effort outside the scale (RPE 11, or the "1" on the way to typing 10) leaves the stored one: it used to clear it. */
    @Test
    fun anEffortOutsideTheScaleLeavesTheStoredOne() = runTest(main) {
        graph.seeder.seedIfNeeded()
        graph.preferences.setEffortScale(EffortScale.RPE)
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("barbell-bench-press"))
        val set = sets(id).first()
        graph.workouts.setSetRir(set.id, 2)
        val vm = viewModel(id)
        vm.uiState.first { it.session != null }

        vm.updateSetField(set.id, SetField.EFFORT, "11")
        vm.flushEdit().join()
        assertEquals(2, sets(id).first().rir)

        vm.updateSetField(set.id, SetField.EFFORT, "9")
        vm.flushEdit().join()
        assertEquals(1, sets(id).first().rir)
    }

    /** A plan whose only day is bench, 3 × 8 at 80 kg. */
    private suspend fun savePlan() {
        graph.seeder.seedIfNeeded()
        val bench = PlanExercise(
            0, graph.exercises.getById("barbell-bench-press")!!, 0, 3, 8, 12, 1, 120, ProgressionRule.DOUBLE_PROGRESSION, null, 80.0,
        )
        graph.plans.saveAsActive(Plan(0, "Test", SplitType.FULL_BODY, Goal.HYPERTROPHY, Clock.System.now(), listOf(PlanDay(0, 0, "Bench day", listOf(bench)))))
    }

    /** What's typed or swiped away just before is settled first, so nothing lands on top of the new sets later. */
    @Test
    fun steeringReplacesAValueStillBeingTypedAndASetBeingDeleted() = runTest(main) {
        savePlan()
        val id = graph.workouts.startPlannedWorkout(graph.plans.observeNextDay().first()!!.id)
        val vm = viewModel(id)
        assertTrue(vm.uiState.first { it.session != null }.canSteer)

        vm.updateSetField(sets(id)[0].id, SetField.WEIGHT, "95")
        vm.deleteSet(sets(id)[2].id)
        vm.steer(SessionSteer.WEIGHT).join()
        vm.flushEdit().join()

        assertEquals(List(3) { 70.0 to 8 }, sets(id).map { it.weightKg to it.reps })
        assertEquals(3, vm.uiState.first { it.session?.isLighter == true }.session!!.exercises.single().sets.size)
    }

    @Test
    fun aFreeWorkoutOrADeloadWeekHasNothingToSteer() = runTest(main) {
        savePlan()
        val free = graph.workouts.startEmptyWorkout()
        assertFalse(viewModel(free).uiState.first { it.session != null }.canSteer)
        graph.workouts.discardWorkout(free)

        graph.preferences.setDeloadUntil(Clock.System.todayIn(TimeZone.currentSystemDefault()))
        val planned = graph.workouts.startPlannedWorkout(graph.plans.observeNextDay().first()!!.id)
        assertFalse(viewModel(planned).uiState.first { it.session != null }.canSteer)
    }

    /** A save that fails (here SQLite rejects it, as with a full disk) shows "Couldn't save" instead of crashing the app. */
    @Test
    fun aFailedSaveIsShownInsteadOfCrashing() = runTest(main) {
        graph.seeder.seedIfNeeded()
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("barbell-bench-press"))
        val set = sets(id).first()
        val vm = viewModel(id)
        vm.uiState.first { it.session != null }
        val shown = mutableListOf<Failure>()
        backgroundScope.launch { graph.errors.messages.collect { shown += it } }
        runCurrent()

        graph.database.useWriterConnection { connection ->
            connection.usePrepared("CREATE TRIGGER reject_set_updates BEFORE UPDATE ON set_entry BEGIN SELECT RAISE(ABORT, 'disk full'); END") { it.step() }
        }
        vm.updateSetField(set.id, SetField.WEIGHT, "80")
        vm.flushEdit().join()
        runCurrent()

        assertEquals(listOf(Failure.SAVE), shown)
    }

    /** Copying last time's set onto a set with a typed value waiting: the copy is the later action and wins. */
    @Test
    fun copyPreviousWinsOverAPendingEdit() = runTest(main) {
        graph.seeder.seedIfNeeded()
        val id = graph.workouts.startEmptyWorkout()
        graph.workouts.addExercises(id, listOf("barbell-bench-press"))
        val set = sets(id).first()
        val vm = viewModel(id)
        vm.uiState.first { it.session != null }

        vm.updateSetField(set.id, SetField.WEIGHT, "60")
        vm.copyPrevious(set.id, PreviousSet(weightKg = 70.0, reps = 6)).join()
        vm.flushEdit().join() // anything still queued would land now

        val after = sets(id).first()
        assertEquals(70.0, after.weightKg!!, 0.0)
        assertEquals(6, after.reps)
        assertNull(after.rir)
    }
}

/** A [DataGraph] on an in-memory database and a temporary DataStore, with cloud sync off. */
internal fun testDataGraph(scope: CoroutineScope): DataGraph {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefsFile = File.createTempFile("prefs", ".preferences_pb").apply { delete(); deleteOnExit() }
    return DataGraph(
        database = SpotterDatabase.configure(
            Room.inMemoryDatabaseBuilder<SpotterDatabase>(context),
            AndroidSQLiteDriver(),
        ).build(),
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { prefsFile },
        clock = Clock.System,
        applicationScope = scope,
        supabaseConfig = SupabaseConfig("", ""),
        sessionStore = { null },
        deviceStore = { error("No device store in tests") },
        appBuild = AppBuild(versionCode = 1),
        catalog = { File("../../core/data/catalog/exercises.json").readText() },
        syncScheduler = object : SyncScheduler {
            override fun schedulePeriodic() = Unit
            override fun syncSoon() = Unit
        },
    )
}
