package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.engine.Fixtures.byId
import com.viktorolsson.spotter.core.engine.Fixtures.library
import com.viktorolsson.spotter.core.model.Limitation
import com.viktorolsson.spotter.core.model.MovementPattern
import com.viktorolsson.spotter.core.model.PlanExercise
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.model.fromKg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SwapTest {
    private fun ranked(id: String, equipment: Set<com.viktorolsson.spotter.core.model.Equipment> = Fixtures.fullGym, limitations: Set<Limitation> = emptySet()) =
        ExerciseSimilarity.rank(byId.getValue(id), library, equipment, limitations).map { it.exercise.id }

    /** The case from PLAN.md: bench busy → DB bench / machine press first. */
    @Test
    fun `bench busy - dumbbell bench and machine press first`() {
        assertEquals(setOf("dumbbell-bench-press", "machine-chest-press"), ranked("barbell-bench-press").take(2).toSet())
    }

    @Test
    fun `top alternatives keep the movement pattern`() {
        listOf("barbell-bench-press", "back-squat", "lat-pulldown", "romanian-deadlift", "dumbbell-lateral-raise", "triceps-pushdown")
            .forEach { id ->
                val pattern = byId.getValue(id).movementPattern
                ranked(id).take(5).forEach { assertEquals(pattern, byId.getValue(it).movementPattern, "$id → $it") }
            }
    }

    @Test
    fun `easier and supported options before harder ones`() {
        val pulldown = ranked("lat-pulldown")
        assertTrue(pulldown.indexOf("assisted-pull-up-machine") < pulldown.indexOf("pull-up"))
        val bench = ranked("barbell-bench-press")
        assertTrue(bench.indexOf("smith-machine-bench-press") < bench.indexOf("push-up"))
    }

    @Test
    fun `respects equipment - limitations - and never suggests the original`() {
        val dumbbells = ranked("barbell-bench-press", Fixtures.dumbbellsOnly)
        assertEquals("dumbbell-bench-press", dumbbells.first())
        dumbbells.forEach { assertTrue(Fixtures.dumbbellsOnly.containsAll(byId.getValue(it).equipment), it) }

        val knee = ranked("back-squat", limitations = setOf(Limitation.KNEE))
        assertTrue(knee.none { it in Rules.excludedFor.getValue(Limitation.KNEE) })
        assertEquals("leg-press", knee.first())
        assertFalse("back-squat" in ranked("back-squat"))

        val excluded = ExerciseSimilarity.rank(byId.getValue("barbell-bench-press"), library, Fixtures.fullGym, exclude = setOf("dumbbell-bench-press"))
        assertFalse(excluded.any { it.exercise.id == "dumbbell-bench-press" })
    }

    @Test
    fun `unrelated exercises are not suggested`() {
        ranked("dumbbell-curl").forEach {
            val pattern = byId.getValue(it).movementPattern
            assertTrue(pattern == MovementPattern.ELBOW_FLEXION || pattern == MovementPattern.VERTICAL_PULL || pattern == MovementPattern.HORIZONTAL_PULL, "$it ($pattern)")
        }
    }

    @Test
    fun `weights convert between exercises of the same family`() {
        fun convert(from: String, kg: Double, to: String, unit: WeightUnit = WeightUnit.KG) =
            WeightConversion.convert(byId.getValue(from), kg, byId.getValue(to), unit)

        assertEquals(40.0, convert("barbell-bench-press", 100.0, "dumbbell-bench-press")!!, 0.001)
        assertEquals(180.0, convert("back-squat", 100.0, "leg-press")!!, 0.001)
        assertEquals(100.0, convert("dumbbell-bench-press", 40.0, "barbell-bench-press")!!, 0.001)
        // 40 kg = 88.2 lb per hand, rounded down to a 5 lb step.
        assertEquals(85.0, WeightUnit.LB.fromKg(convert("barbell-bench-press", 100.0, "dumbbell-bench-press", WeightUnit.LB)!!), 0.01)
        // Different anchor families or unloaded targets can't be converted.
        assertNull(convert("barbell-bench-press", 100.0, "back-squat"))
        assertNull(convert("lat-pulldown", 60.0, "pull-up"))
    }

    @Test
    fun `a Strength lift keeps its wave in a swap only while it has a training max`() {
        val bench = PlanExercise(1, byId.getValue("barbell-bench-press"), 0, 4, 2, 8, null, 180, ProgressionRule.LINEAR, null, null, 100.0, 3, isWave = true)
        assertTrue(bench.swappedFor(byId.getValue("dumbbell-bench-press"), null, WeightUnit.KG).isWave)
        assertFalse(bench.swappedFor(byId.getValue("push-up"), null, WeightUnit.KG).isWave)
        // A lunge converts from a squat, but isn't a lift for heavy doubles.
        val squat = bench.copy(exercise = byId.getValue("back-squat"))
        val lunge = Fixtures.library.first { it.movementPattern == MovementPattern.LUNGE && WeightConversion.convert(squat.exercise, 100.0, it, WeightUnit.KG) != null }
        val swapped = squat.swappedFor(lunge, null, WeightUnit.KG)
        assertFalse(swapped.isWave)
        assertNull(swapped.trainingMaxKg)
    }

    @Test
    fun `a swap in the plan takes the training max and rep range along only when they fit`() {
        fun swapped(from: String, to: String, reps: IntRange, trainingMaxKg: Double? = null) =
            PlanExercise(1, byId.getValue(from), 0, 3, reps.first, reps.last, null, 120, ProgressionRule.LINEAR, null, null, trainingMaxKg, cycleWeek = 3)
                .swappedFor(byId.getValue(to), startingWeightKg = null, WeightUnit.KG)
                .let { Triple(it.repMin..it.repMax, it.trainingMaxKg, it.cycleWeek) }

        assertEquals(Triple(5..8, null, 3), swapped("barbell-bench-press", "dumbbell-bench-press", 5..8))
        assertEquals(Triple(1..5, 40.0, 3), swapped("barbell-bench-press", "dumbbell-bench-press", 1..5, trainingMaxKg = 100.0))
        assertEquals(Triple(6..10, null, 1), swapped("barbell-bench-press", "push-up", 1..5, trainingMaxKg = 100.0))
        assertEquals(Triple(10..15, null, 3), swapped("plank", "dead-bug", 45..60))
        assertEquals(Triple(45..60, null, 3), swapped("plank", "hollow-body-hold", 45..60))
    }
}
