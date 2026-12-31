package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.engine.Fixtures.byId
import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.model.ProgressionRule
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.model.fromKg
import com.viktorolsson.spotter.core.model.toKg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProgressionTest {
    private fun input(
        id: String = "barbell-bench-press",
        rule: ProgressionRule = ProgressionRule.DOUBLE_PROGRESSION,
        sets: Int = 3,
        repMin: Int = 8,
        repMax: Int = 12,
        targetRir: Int? = 2,
        history: List<List<LoggedSet>> = emptyList(),
        start: Double? = 60.0,
        unit: WeightUnit = WeightUnit.KG,
        roughDays: Set<Int> = emptySet(),
        carriedOver: LiftResult? = null,
    ) = ProgressionInput(byId.getValue(id), rule, sets, repMin, repMax, targetRir, history, start, unit, roughDays, carriedOver)

    private fun sets(weight: Double?, vararg reps: Int, rir: Int? = null) = reps.map { LoggedSet(weight, it, rir) }

    private fun ProgressionTarget.weights() = sets.map { it.weightKg }
    private fun ProgressionTarget.reps() = sets.map { it.reps }

    @Test
    fun `first time uses the calibration estimate at the bottom of the range`() {
        val target = Progression.next(input())
        assertEquals(ProgressionReason.CALIBRATION, target.reason)
        assertEquals(listOf(60.0, 60.0, 60.0), target.weights())
        assertEquals(listOf(8, 8, 8), target.reps())

        val noEstimate = Progression.next(input(id = "dumbbell-lateral-raise", start = null))
        assertEquals(ProgressionReason.FIRST_TIME, noEstimate.reason)
        assertNull(noEstimate.sets.first().weightKg)
    }

    @Test
    fun `double progression adds a rep per set until every set hits the top`() {
        val target = Progression.next(input(history = listOf(sets(60.0, 10, 9, 8))))
        assertEquals(ProgressionReason.ADD_REPS, target.reason)
        assertEquals(listOf(60.0, 60.0, 60.0), target.weights())
        assertEquals(listOf(11, 10, 9), target.reps())

        val capped = Progression.next(input(history = listOf(sets(60.0, 12, 12, 11))))
        assertEquals(listOf(12, 12, 12), capped.reps())
    }

    @Test
    fun `double progression adds weight and drops to the bottom once all sets hit the top`() {
        val target = Progression.next(input(history = listOf(sets(60.0, 12, 12, 12))))
        assertEquals(ProgressionReason.INCREASE_WEIGHT, target.reason)
        assertEquals(listOf(62.5, 62.5, 62.5), target.weights())
        assertEquals(listOf(8, 8, 8), target.reps())
    }

    @Test
    fun `fewer sets than planned is not the top of the range`() {
        val target = Progression.next(input(history = listOf(sets(60.0, 12, 12))))
        assertEquals(ProgressionReason.ADD_REPS, target.reason)
        assertEquals(60.0, target.sets.first().weightKg!!, 0.0)
    }

    @Test
    fun `increments follow the equipment and unit`() {
        val dumbbell = Progression.next(input(id = "dumbbell-curl", history = listOf(sets(12.0, 12, 12, 12))))
        assertEquals(14.0, dumbbell.sets.first().weightKg!!, 0.001)

        val lb = Progression.next(input(unit = WeightUnit.LB, history = listOf(sets(WeightUnit.LB.toKgOf(135.0), 12, 12, 12))))
        assertEquals(140.0, WeightUnit.LB.fromKg(lb.sets.first().weightKg!!), 0.01)
    }

    @Test
    fun `linear adds weight every successful session - more for lower body`() {
        // Range 3–6: linear target is 4 reps.
        val bench = Progression.next(input(rule = ProgressionRule.LINEAR, repMin = 3, repMax = 6, history = listOf(sets(80.0, 4, 4, 5))))
        assertEquals(ProgressionReason.INCREASE_WEIGHT, bench.reason)
        assertEquals(listOf(82.5, 82.5, 82.5), bench.weights())
        assertEquals(listOf(4, 4, 4), bench.reps())

        val squat = Progression.next(
            input(id = "back-squat", rule = ProgressionRule.LINEAR, repMin = 3, repMax = 6, history = listOf(sets(100.0, 4, 4, 4))),
        )
        assertEquals(105.0, squat.sets.first().weightKg!!, 0.001)
    }

    @Test
    fun `a miss repeats the weight - two misses in a row reset by ten percent`() {
        val once = Progression.next(input(rule = ProgressionRule.LINEAR, repMin = 3, repMax = 6, history = listOf(sets(100.0, 4, 3, 2))))
        assertEquals(ProgressionReason.REPEAT, once.reason)
        assertEquals(100.0, once.sets.first().weightKg!!, 0.0)

        val twice = Progression.next(
            input(rule = ProgressionRule.LINEAR, repMin = 3, repMax = 6, history = listOf(sets(100.0, 4, 3, 2), sets(100.0, 3, 3, 2))),
        )
        assertEquals(ProgressionReason.RESET_AFTER_MISSES, twice.reason)
        assertEquals(90.0, twice.sets.first().weightKg!!, 0.001)

        val doubleMiss = Progression.next(input(history = listOf(sets(60.0, 7, 6, 6))))
        assertEquals(ProgressionReason.REPEAT, doubleMiss.reason)
        assertEquals(listOf(8, 8, 8), doubleMiss.reps())
    }

    @Test
    fun `logged RIR far from target overrides the default`() {
        val tooHard = Progression.next(input(history = listOf(sets(60.0, 12, 12, 12, rir = 0))))
        assertEquals(ProgressionReason.HOLD_TOO_HARD, tooHard.reason)
        assertEquals(60.0, tooHard.sets.first().weightKg!!, 0.0)

        val tooEasy = Progression.next(input(history = listOf(sets(60.0, 10, 10, 10, rir = 4))))
        assertEquals(ProgressionReason.INCREASE_TOO_EASY, tooEasy.reason)
        assertEquals(62.5, tooEasy.sets.first().weightKg!!, 0.001)

        val onTarget = Progression.next(input(history = listOf(sets(60.0, 12, 12, 12, rir = 2))))
        assertEquals(ProgressionReason.INCREASE_WEIGHT, onTarget.reason)
    }

    @Test
    fun `bodyweight exercises progress reps up to the top of the range`() {
        val target = Progression.next(input(id = "push-up", start = null, history = listOf(sets(null, 10, 9, 8))))
        assertEquals(listOf(11, 10, 9), target.reps())
        assertNull(target.sets.first().weightKg)

        val top = Progression.next(input(id = "push-up", start = null, history = listOf(sets(null, 12, 12, 12))))
        assertEquals(ProgressionReason.BODYWEIGHT_TOP_OF_RANGE, top.reason)
    }

    @Test
    fun `holds progress in seconds - five at a time`() {
        val plank = input(id = "plank", repMin = 30, repMax = 60, targetRir = null, start = null, history = listOf(sets(null, 30, 30, 25)))
        assertEquals(listOf(35, 35, 30), Progression.next(plank).reps())

        val top = Progression.next(plank.copy(history = listOf(sets(null, 60, 60, 60))))
        assertEquals(ProgressionReason.BODYWEIGHT_TOP_OF_RANGE, top.reason)
    }

    @Test
    fun `no progression keeps last session's weight and reps`() {
        val none = input(rule = ProgressionRule.NONE)
        val topped = Progression.next(none.copy(history = listOf(sets(60.0, 12, 12, 12))))
        assertEquals(ProgressionReason.REPEAT, topped.reason)
        assertEquals(listOf(60.0, 60.0, 60.0), topped.weights())
        assertEquals(listOf(12, 12, 12), topped.reps())

        val tooEasy = Progression.next(none.copy(history = listOf(sets(60.0, 10, 10, 9, rir = 5))))
        assertEquals(listOf(60.0, 60.0, 60.0), tooEasy.weights())
        assertEquals(listOf(10, 10, 9), tooEasy.reps())

        // Two misses in a row don't take weight off either.
        val missed = Progression.next(none.copy(history = listOf(sets(60.0, 5, 5, 4), sets(60.0, 6, 5, 5))))
        assertEquals(listOf(60.0, 60.0, 60.0), missed.weights())
    }

    @Test
    fun `no progression keeps bodyweight reps and hold times`() {
        val pullUps = input(id = "pull-up", rule = ProgressionRule.NONE, start = null, history = listOf(sets(null, 9, 8, 8)))
        assertEquals(listOf(9, 8, 8), Progression.next(pullUps).reps())

        val plank = input(id = "plank", rule = ProgressionRule.NONE, repMin = 30, repMax = 60, targetRir = null, start = null, history = listOf(sets(null, 40, 40, 35)))
        assertEquals(listOf(40, 40, 35), Progression.next(plank).reps())
    }

    private fun WeightUnit.toKgOf(value: Double) = toKg(value)

    @Test
    fun `a missed rough day is skipped and targets come from the last normal session`() {
        val history = listOf(sets(60.0, 6, 5, 5), sets(60.0, 10, 9, 8))
        val target = Progression.next(input(history = history, roughDays = setOf(0)))
        assertEquals(ProgressionReason.ADD_REPS, target.reason)
        assertEquals(listOf(60.0, 60.0, 60.0), target.weights())
        assertEquals(listOf(11, 10, 9), target.reps())
    }

    @Test
    fun `rough-day misses never add up to a reset`() {
        val missed = sets(60.0, 6, 5, 5)
        val normal = Progression.next(input(history = listOf(missed, missed)))
        assertEquals(ProgressionReason.RESET_AFTER_MISSES, normal.reason)

        // The newest miss was a rough day: only one normal miss, so no reset.
        val rough = Progression.next(input(history = listOf(missed, missed, sets(60.0, 10, 9, 8)), roughDays = setOf(0)))
        assertEquals(listOf(60.0, 60.0, 60.0), rough.weights())
        assertEquals(ProgressionReason.REPEAT, rough.reason)
    }

    @Test
    fun `a rough day that hit the top still earns the increase without the RIR hold`() {
        val hardButDone = sets(60.0, 12, 12, 12, rir = 0)
        assertEquals(ProgressionReason.HOLD_TOO_HARD, Progression.next(input(history = listOf(hardButDone))).reason)

        val target = Progression.next(input(history = listOf(hardButDone), roughDays = setOf(0)))
        assertEquals(ProgressionReason.INCREASE_WEIGHT, target.reason)
        assertEquals(listOf(62.5, 62.5, 62.5), target.weights())
    }

    @Test
    fun `a missed rough day with nothing before it repeats the weight at the usual target`() {
        val target = Progression.next(input(history = listOf(sets(60.0, 6, 5, 5)), roughDays = setOf(0)))
        assertEquals(ProgressionReason.REPEAT, target.reason)
        assertEquals(listOf(60.0, 60.0, 60.0), target.weights())
        assertEquals(listOf(8, 8, 8), target.reps())
    }

    private val bench = byId.getValue("barbell-bench-press")

    private fun ease(steer: SessionSteer, sets: List<SetTarget>, id: String = "barbell-bench-press") =
        Deload.ease(sets, steer, byId.getValue(id), WeightUnit.KG)

    @Test
    fun `each choice makes only what it names easier`() {
        val planned = List(3) { SetTarget(80.0, 9) }
        assertEquals(planned, ease(SessionSteer.AS_PLANNED, planned))
        assertEquals(List(2) { SetTarget(70.0, 9) }, ease(SessionSteer.WEIGHT_AND_SETS, planned)) // 72 rounds down to a plate
        assertEquals(List(3) { SetTarget(70.0, 9) }, ease(SessionSteer.WEIGHT, planned))
        assertEquals(List(2) { SetTarget(80.0, 9) }, ease(SessionSteer.SETS, planned))
        assertEquals(List(3) { SetTarget(80.0, 7) }, ease(SessionSteer.REPS, planned))
    }

    @Test
    fun `a deload week cuts sets and weight and drops reps to the bottom of the range`() {
        assertEquals(List(2) { SetTarget(70.0, 6) }, Deload.lighten(List(3) { SetTarget(80.0, 9) }, bench, repMin = 6, WeightUnit.KG))
    }

    @Test
    fun `fewer sets never goes under two`() {
        fun left(planned: Int) = ease(SessionSteer.SETS, List(planned) { SetTarget(80.0, 8) }).size
        assertEquals(listOf(1, 2, 2, 2, 3, 4), (1..6).map(::left))
    }

    @Test
    fun `fewer reps takes off at least one and leaves at least one`() {
        fun left(planned: Int) = ease(SessionSteer.REPS, listOf(SetTarget(80.0, planned))).single().reps
        assertEquals(listOf(1, 1, 2, 4, 6, 8, 10, 12), listOf(1, 2, 3, 5, 8, 10, 12, 15).map(::left))
    }

    @Test
    fun `fewer reps shortens a hold in five second steps`() {
        fun left(planned: Int) = ease(SessionSteer.REPS, listOf(SetTarget(null, planned)), "plank").single().reps
        assertEquals(listOf(3, 5, 5, 25, 50), listOf(3, 5, 10, 30, 60).map(::left))
    }

    @Test
    fun `less weight leaves bodyweight work as planned and never adds weight`() {
        val pullUps = List(3) { SetTarget(null, 8) }
        assertEquals(pullUps, ease(SessionSteer.WEIGHT, pullUps, "pull-up"))
        // The empty bar is as light as it gets, also for someone who logs a 15 kg one.
        assertEquals(20.0, ease(SessionSteer.WEIGHT, listOf(SetTarget(20.0, 8))).single().weightKg)
        assertEquals(15.0, ease(SessionSteer.WEIGHT, listOf(SetTarget(15.0, 8))).single().weightKg)
    }

    @Test
    fun `an eased 5-3-1 session keeps its week but has no AMRAP set`() {
        val week1 = FiveThreeOne.targets(100.0, week = 1, bench, WeightUnit.KG)
        assertEquals(listOf(57.5, 67.5, 75.0), ease(SessionSteer.WEIGHT, week1).map { it.weightKg })
        assertEquals(listOf(65.0, 75.0), ease(SessionSteer.SETS, week1).map { it.weightKg })
        assertEquals(listOf(4, 4, 4), ease(SessionSteer.REPS, week1).map { it.reps })
        SessionSteer.entries.filter { it != SessionSteer.AS_PLANNED }.forEach { steer ->
            assertTrue(ease(steer, week1).none { it.amrap }, "$steer")
        }
    }

    @Test
    fun `a new rep range starts from what the lift was done with in the old one`() {
        // 50 × 10 is a 1RM of 66.7 kg: heavier for 5 reps, lighter for 12, never the plan's own estimate.
        val fewer = Progression.next(input(repMin = 5, repMax = 8, history = listOf(sets(50.0, 10, 9, 9)), start = 30.0, carriedOver = LiftResult(50.0, 10)))
        assertEquals(ProgressionReason.CALIBRATION, fewer.reason)
        assertEquals(List(3) { 52.5 to 5 }, fewer.sets.map { it.weightKg to it.reps })
        val more = Progression.next(input(repMin = 12, repMax = 15, history = listOf(sets(50.0, 10, 9, 9)), carriedOver = LiftResult(50.0, 10)))
        assertEquals(List(3) { 45.0 to 12 }, more.sets.map { it.weightKg to it.reps })
    }
}
