package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.engine.Fixtures.byId
import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StrengthWaveTest {
    private val bench = byId.getValue("barbell-bench-press")
    private val deadlift = byId.getValue("deadlift")
    private val max = 62.5 // 90 % of a 70 kg 1RM

    private fun asked(week: Int, exercise: Exercise = bench, max: Double = this.max) = StrengthWave.targets(max, week, exercise, WeightUnit.KG)

    /** The week done as asked, except [reps] on its last set or its + set, or everything [lighterBy] kg lighter. */
    private fun done(week: Int, reps: Int? = null, lighterBy: Double = 0.0): List<SetTarget> {
        val sets = asked(week)
        val deciding = sets.indexOfFirst { it.amrap }.takeIf { it >= 0 } ?: sets.lastIndex
        return sets.mapIndexed { i, set -> set.copy(weightKg = set.weightKg!! - lighterBy, reps = reps?.takeIf { i == deciding } ?: set.reps) }
    }

    private fun after(week: Int, sets: List<SetTarget>, missedBefore: Boolean = false) =
        StrengthWave.advance(max, week, sets, missedBefore, bench, WeightUnit.KG)

    @Test
    fun `each week mixes weight and reps its own way`() {
        assertEquals(listOf(50.0 to 8, 55.0 to 6, 60.0 to 3), asked(1).map { it.weightKg to it.reps })
        assertEquals(List(5) { 55.0 to 5 }, asked(2).map { it.weightKg to it.reps })
        assertEquals(listOf(52.5 to 5, 57.5 to 3, 62.5 to 2, 47.5 to 8), asked(3).map { it.weightKg to it.reps })
        assertEquals(List(3) { 37.5 to 5 }, asked(4).map { it.weightKg to it.reps })
        assertEquals(listOf(2, null, 2, null), (1..4).map { week -> asked(week).indexOfFirst { it.amrap }.takeIf { it >= 0 } })
    }

    @Test
    fun `deadlifts do three volume sets`() = assertEquals(3, asked(2, deadlift).size)

    @Test
    fun `a week done moves on and the wave ends heavier`() {
        assertEquals(max to 2, after(1, done(1)))
        assertEquals(max to 3, after(2, done(2)))
        assertEquals(max to 4, after(3, done(3, reps = 9)))
        assertEquals(65.0 to 1, after(4, done(4)))
        assertEquals(105.0 to 1, StrengthWave.advance(100.0, 4, emptyList(), false, deadlift, WeightUnit.KG))
    }

    @Test
    fun `an easy ramp raises the weights at once`() {
        assertEquals(max to 2, after(1, done(1, reps = 5)))
        assertEquals(65.0 to 2, after(1, done(1, reps = 6)))
    }

    @Test
    fun `a miss repeats the week and a second one in a row lowers the weights`() {
        assertEquals(max to 2, after(2, done(2, reps = 3)))
        assertEquals(55.0 to 2, after(2, done(2, reps = 3), missedBefore = true))
        assertEquals(max to 3, after(3, done(3, reps = 1)))
        // Fewer kilos than asked don't pass the week, however many reps.
        assertEquals(max to 1, after(1, done(1, reps = 12, lighterBy = 10.0)))
    }

    @Test
    fun `a week whose deciding set was skipped is repeated without counting as a miss`() {
        assertEquals(max to 1, after(1, done(1).take(2), missedBefore = true))
        assertEquals(max to 2, after(2, done(2).take(4), missedBefore = true))
        assertFalse(StrengthWave.missed(max, 3, done(3).take(2), bench, WeightUnit.KG))
    }
}
