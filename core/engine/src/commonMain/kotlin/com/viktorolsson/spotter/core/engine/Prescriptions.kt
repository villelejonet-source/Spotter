package com.viktorolsson.spotter.core.engine

import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.ExperienceLevel
import com.viktorolsson.spotter.core.model.Goal
import com.viktorolsson.spotter.core.model.Mechanics
import com.viktorolsson.spotter.core.model.isTimed

/** Sets are a range; experience picks within it (new → low end, advanced → high end). */
data class Prescription(
    val setsLow: Int,
    val setsHigh: Int,
    val repMin: Int,
    val repMax: Int,
    val targetRir: Int,
    val restSeconds: Int,
) {
    fun sets(experience: ExperienceLevel): Int = when (experience) {
        ExperienceLevel.NEW -> setsLow
        ExperienceLevel.INTERMEDIATE -> (setsLow + setsHigh) / 2
        ExperienceLevel.ADVANCED -> setsHigh
    }
}

/** Holds (plank and friends) are prescribed in seconds, whatever the goal. */
fun timedHoldSeconds(experience: ExperienceLevel): IntRange = when (experience) {
    ExperienceLevel.NEW -> 20..40
    else -> 30..60
}

/** The range for an exercise put in a plan without a goal's [prescription]: seconds for a hold, reps for the rest. */
fun defaultReps(exercise: Exercise): IntRange = when {
    exercise.isTimed -> timedHoldSeconds(ExperienceLevel.INTERMEDIATE)
    exercise.mechanics == Mechanics.COMPOUND -> 6..10
    else -> 10..15
}

/**
 * Goal parameters from the plan. Secondary compounds use the main lift's rep range
 * with accessory-level sets and a little less rest.
 */
internal fun prescription(goal: Goal, role: SlotRole): Prescription = when (goal) {
    Goal.STRENGTH -> when (role) {
        SlotRole.MAIN -> Prescription(3, 5, 3, 6, targetRir = 2, restSeconds = 180)
        SlotRole.SECONDARY -> Prescription(3, 4, 5, 8, targetRir = 2, restSeconds = 150)
        SlotRole.ACCESSORY -> Prescription(3, 3, 6, 10, targetRir = 2, restSeconds = 120)
    }
    Goal.HYPERTROPHY -> when (role) {
        SlotRole.MAIN -> Prescription(3, 4, 6, 12, targetRir = 1, restSeconds = 150)
        SlotRole.SECONDARY -> Prescription(3, 4, 8, 12, targetRir = 1, restSeconds = 120)
        SlotRole.ACCESSORY -> Prescription(3, 3, 10, 15, targetRir = 1, restSeconds = 90)
    }
    Goal.GENERAL_FITNESS -> when (role) {
        SlotRole.MAIN -> Prescription(3, 3, 8, 12, targetRir = 2, restSeconds = 120)
        SlotRole.SECONDARY -> Prescription(3, 3, 8, 12, targetRir = 2, restSeconds = 90)
        SlotRole.ACCESSORY -> Prescription(2, 3, 10, 15, targetRir = 2, restSeconds = 75)
    }
    Goal.FAT_LOSS -> when (role) {
        SlotRole.MAIN -> Prescription(3, 3, 8, 12, targetRir = 2, restSeconds = 90)
        SlotRole.SECONDARY -> Prescription(3, 3, 10, 12, targetRir = 2, restSeconds = 75)
        SlotRole.ACCESSORY -> Prescription(2, 3, 12, 15, targetRir = 2, restSeconds = 60)
    }
}
