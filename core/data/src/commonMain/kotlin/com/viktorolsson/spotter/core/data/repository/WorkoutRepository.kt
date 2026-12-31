package com.viktorolsson.spotter.core.data.repository

import com.viktorolsson.spotter.core.model.ProgressionReason
import com.viktorolsson.spotter.core.data.db.entity.PlanExerciseEntity
import com.viktorolsson.spotter.core.engine.SetTarget
import com.viktorolsson.spotter.core.engine.SteerPreview
import com.viktorolsson.spotter.core.engine.StrengthWave
import com.viktorolsson.spotter.core.engine.FiveThreeOne
import com.viktorolsson.spotter.core.data.db.SpotterDatabase
import com.viktorolsson.spotter.core.data.db.dao.ExerciseDao
import com.viktorolsson.spotter.core.data.db.dao.PlanDao
import com.viktorolsson.spotter.core.data.db.dao.WorkoutDao
import com.viktorolsson.spotter.core.data.db.entity.PersonalRecordEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanExerciseWithExercise
import com.viktorolsson.spotter.core.data.db.entity.SessionExerciseEntity
import com.viktorolsson.spotter.core.data.db.entity.SessionWithExercises
import com.viktorolsson.spotter.core.data.db.entity.SessionExerciseWithSets
import com.viktorolsson.spotter.core.data.db.entity.SetEntryEntity
import com.viktorolsson.spotter.core.data.db.entity.WorkoutSessionEntity
import com.viktorolsson.spotter.core.data.db.toModel
import com.viktorolsson.spotter.core.data.db.toTarget
import com.viktorolsson.spotter.core.data.db.toPrevious
import com.viktorolsson.spotter.core.data.db.withTransaction
import com.viktorolsson.spotter.core.engine.Deload
import com.viktorolsson.spotter.core.engine.ExerciseBests
import com.viktorolsson.spotter.core.engine.LoggedSet
import com.viktorolsson.spotter.core.engine.PersonalRecords
import com.viktorolsson.spotter.core.engine.Progression
import com.viktorolsson.spotter.core.engine.ProgressionInput
import com.viktorolsson.spotter.core.engine.WarmUps
import com.viktorolsson.spotter.core.engine.WeightConversion
import com.viktorolsson.spotter.core.engine.repsWhenSwapped
import com.viktorolsson.spotter.core.engine.swappedFor
import com.viktorolsson.spotter.core.model.Exercise
import com.viktorolsson.spotter.core.model.PreviousSet
import com.viktorolsson.spotter.core.model.SessionSteer
import com.viktorolsson.spotter.core.model.SetType
import com.viktorolsson.spotter.core.model.isRoughDay
import com.viktorolsson.spotter.core.model.TIMED_EXERCISE_IDS
import com.viktorolsson.spotter.core.model.WeightUnit
import com.viktorolsson.spotter.core.model.isLift
import com.viktorolsson.spotter.core.model.WorkoutSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Every edit is written straight to Room, so an in-progress workout survives a
 * crash, a phone call or the process being killed. There is no "save" step.
 */
class WorkoutRepository(
    private val db: SpotterDatabase,
    private val dao: WorkoutDao,
    private val planDao: PlanDao,
    private val exerciseDao: ExerciseDao,
    private val preferences: UserPreferencesRepository,
    private val clock: Clock,
) {
    fun observeActiveSession(): Flow<ActiveSession?> =
        dao.observeActiveSession().map { it?.let { s -> ActiveSession(s.id, s.startedAt) } }

    fun observeSession(sessionId: Long): Flow<WorkoutSession?> =
        dao.observeSessionWithExercises(sessionId).map { it?.toModel() }

    suspend fun getSession(sessionId: Long): WorkoutSession? = dao.getSessionWithExercises(sessionId)?.toModel()

    /** Starts an empty workout, or returns the one already in progress (only one can be active). */
    /** [readiness] is the check-in before starting (1–5), null when skipped. */
    suspend fun startEmptyWorkout(readiness: Int? = null): Long = db.withTransaction {
        dao.getActiveSession()?.id ?: dao.insertSession(
            WorkoutSessionEntity(
                startedAt = clock.now(),
                endedAt = null,
                planDayId = null,
                notes = null,
                perceivedDifficulty = null,
                readiness = readiness,
            ),
        )
    }

    /** The workout in progress, if any (only one can be). */
    suspend fun activeSessionId(): Long? = dao.getActiveSession()?.id

    /**
     * Starts the given plan day (or returns the workout already in progress). Each
     * exercise keeps its plan link, rest and superset, and its sets are pre-filled with
     * the progression target computed from the last two sessions of that exercise
     * (or the plan's calibration estimate the first time), made easier as [steer] says.
     * Null leaves that to whether a deload week is running.
     */
    suspend fun startPlannedWorkout(planDayId: Long, readiness: Int? = null, steer: SessionSteer? = null): Long = db.withTransaction {
        dao.getActiveSession()?.let { return@withTransaction it.id }
        val day = planDao.getDay(planDayId) ?: error("No plan day $planDayId")
        val prefs = preferences.preferences.first()
        val unit = prefs.weightUnit
        val deloadWeek = steer == null && prefs.isDeload(clock.todayIn(TimeZone.currentSystemDefault()))
        val targets = plannedTargets(day.exercises.sortedBy { it.planExercise.position }, unit)
            .map { if (deloadWeek) it.deloaded(unit) else it.steered(steer, unit) }
        val sessionId = dao.insertSession(
            WorkoutSessionEntity(
                startedAt = clock.now(),
                endedAt = null,
                planDayId = planDayId,
                notes = null,
                perceivedDifficulty = null,
                isDeload = deloadWeek || targets.any { it.reason == ProgressionReason.DELOAD },
                readiness = readiness,
            ),
        )
        targets.forEachIndexed { position, planned -> insertPlannedExercise(sessionId, position, planned) }
        sessionId
    }

    /** What each choice would do to [planDayId]'s first weighted exercise (its first one if none is). */
    suspend fun steerPreview(planDayId: Long): SteerPreview? {
        val day = planDao.getDay(planDayId) ?: return null
        val unit = preferences.preferences.first().weightUnit
        return plannedTargets(day.exercises.sortedBy { it.planExercise.position }, unit).preview(unit)
    }

    /** [steerPreview] for the workout in progress: an exercise that still has sets to change; null when none has. */
    suspend fun steerPreviewForSession(sessionId: Long): SteerPreview? {
        val session = dao.getSessionWithExercises(sessionId) ?: return null
        val unit = preferences.preferences.first().weightUnit
        return steerable(session, unit).filter { (entry, _) -> entry.workingSets().any { it.completedAt == null } }.map { it.second }.preview(unit)
    }

    private fun List<PlannedTargets>.preview(unit: WeightUnit): SteerPreview? {
        val shown = firstOrNull { it.sets.first().weightKg != null } ?: firstOrNull() ?: return null
        return SteerPreview(shown.exercise, SessionSteer.entries.associateWith { shown.steered(it, unit).sets }, unit)
    }

    /**
     * Changes what's easier in the workout in progress. Sets not ticked yet are worked out from
     * the plan again, so choices never add up and [SessionSteer.AS_PLANNED] brings the plan back;
     * ticked sets and warm-ups stay. Exercises that no longer match the plan (added or swapped)
     * keep the sets they have.
     *
     * The session is lighter when a set was or will be easier than planned, whatever the last
     * choice: easier sets already done would otherwise pull the next targets down.
     */
    suspend fun steerSession(sessionId: Long, steer: SessionSteer) = db.withTransaction {
        val session = dao.getSessionWithExercises(sessionId)?.takeIf { it.session.endedAt == null } ?: return@withTransaction
        val unit = preferences.preferences.first().weightUnit
        val steerable = steerable(session, unit)
        val others = session.exercises - steerable.map { it.first }.toSet()
        var lighter = others.any { entry ->
            entry.sessionExercise.progressionReason == ProgressionReason.DELOAD && entry.workingSets().any { it.completedAt != null }
        }
        steerable.forEach { (entry, planned) ->
            val (done, open) = entry.workingSets().partition { it.completedAt != null }
            val doneEasier = session.session.isDeload && done.zip(planned.sets).any { (set, target) -> set.isBelow(target) }
            val left = planned.steered(steer, unit).sets.drop(done.size)
            val easier = doneEasier || left != planned.sets.drop(done.size)
            lighter = lighter || easier
            if (open.isEmpty() && left.isEmpty()) return@forEach
            val reason = if (easier) ProgressionReason.DELOAD else planned.reason
            dao.updateSessionExercises(listOf(entry.sessionExercise.copy(progressionReason = reason)))
            // With no planned weight, one typed on the sets still to do stays.
            dao.updateSets(open.zip(left) { set, new -> set.copy(weightKg = new.weightKg ?: set.weightKg, reps = new.reps, setType = SetType.WORKING, isAmrap = new.amrap) })
            val end = entry.sets.maxOfOrNull { it.position } ?: -1
            dao.insertSets(
                left.drop(open.size).mapIndexed { i, new ->
                    newSet(entry.sessionExercise.id, end + 1 + i, new.copy(weightKg = new.weightKg ?: open.lastOrNull()?.weightKg))
                },
            )
            open.drop(left.size).forEach { deleteSet(it.id) }
        }
        dao.updateSessionDeload(sessionId, lighter)
    }

    /** The exercises that are still the plan's own, in order, each with its targets as planned and what's done so far. */
    private suspend fun steerable(session: SessionWithExercises, unit: WeightUnit): List<Pair<SessionExerciseWithSets, PlannedTargets>> {
        // A swap halfway leaves two exercises on the same plan link: neither is the planned one any more.
        val entries = session.exercises.sortedBy { it.sessionExercise.position }
            .groupBy { it.sessionExercise.planExerciseId }.values.mapNotNull { it.singleOrNull() }
            .filter { it.planExercise?.exerciseId == it.exercise.id && it.sessionExercise.substitutedFromExerciseId == null }
        val planned = plannedTargets(entries.mapNotNull { entry -> entry.planExercise?.let { PlanExerciseWithExercise(it, entry.exercise) } }, unit)
        return entries.zip(planned) { entry, targets -> entry to targets.after(entry.workingSets().filter { it.completedAt != null }) }
    }

    private fun SessionExerciseWithSets.workingSets() = sets.filter { it.setType != SetType.WARMUP }.sortedBy { it.position }

    private fun SetEntryEntity.isBelow(target: SetTarget): Boolean =
        (weightKg ?: 0.0) < (target.weightKg ?: 0.0) || (reps ?: 0) < target.reps

    /** One planned exercise's targets for its next session. */
    private data class PlannedTargets(
        val planExercise: PlanExerciseEntity,
        val exercise: Exercise,
        /** Null for a 5/3/1 or Strength lift done as its week says, which explains the weights. */
        val reason: ProgressionReason?,
        val cycleWeek: Int?,
        val sets: List<SetTarget>,
        /** The share of the planned weight the sets already done had, at its lowest (see [Deload.ease]). */
        val lifted: Double = 1.0,
    ) {
        /** With [done] ticked already: their weight stands in for one the plan doesn't have. */
        fun after(done: List<SetEntryEntity>): PlannedTargets {
            val pickedKg = done.mapNotNull { it.weightKg }.maxOrNull()?.takeIf { it > 0 }
            val sets = sets.map { it.copy(weightKg = it.weightKg ?: pickedKg) }
            val shares = done.zip(sets) { set, target ->
                target.weightKg?.let { planned -> set.weightKg?.div(planned) }.takeIf { set.setType != SetType.DROP }
            }
            return copy(sets = sets, lifted = shares.filterNotNull().minOrNull() ?: 1.0)
        }

        fun steered(steer: SessionSteer?, unit: WeightUnit): PlannedTargets {
            val eased = Deload.ease(sets, steer ?: return this, exercise, unit, lifted)
            return if (eased == sets) this else copy(sets = eased, reason = ProgressionReason.DELOAD)
        }

        fun deloaded(unit: WeightUnit): PlannedTargets = when (val trainingMax = planExercise.trainingMaxKg) {
            null -> copy(sets = Deload.lighten(sets, exercise, planExercise.repMin, unit), reason = ProgressionReason.DELOAD)
            else -> copy(sets = planExercise.cycleSets(trainingMax, FiveThreeOne.DELOAD_WEEK, exercise, unit), cycleWeek = FiveThreeOne.DELOAD_WEEK)
        }
    }

    private suspend fun plannedTargets(planned: List<PlanExerciseWithExercise>, unit: WeightUnit): List<PlannedTargets> {
        // A few queries for the whole day, instead of one history read per exercise. Four sessions,
        // so two normal ones are left when the newest were rough days.
        val histories = recentHistoryFor(planned.map { it.planExercise }, sessions = 4)
        val known = if (histories.values.any { it.otherRepRange }) dao.knownLifts(clock.now()) else emptyMap()
        return planned.map { (pe, entity) ->
            val exercise = entity.toModel()
            val trainingMax = pe.trainingMaxKg
            if (trainingMax != null) {
                return@map PlannedTargets(pe, exercise, reason = null, pe.cycleWeek, pe.cycleSets(trainingMax, pe.cycleWeek, exercise, unit))
            }
            val history = histories.getValue(pe.id)
            val target = Progression.next(
                ProgressionInput(
                    exercise = exercise,
                    rule = pe.progressionRule,
                    sets = pe.sets,
                    repMin = pe.repMin,
                    repMax = pe.repMax,
                    targetRir = pe.targetRir,
                    history = history.sessions.map { it.sets },
                    startingWeightKg = pe.startingWeightKg,
                    unit = unit,
                    roughDays = history.sessions.withIndex().filter { it.value.roughDay }.map { it.index }.toSet(),
                    carriedOver = if (history.otherRepRange) known[pe.exerciseId] else null,
                ),
            )
            PlannedTargets(pe, exercise, target.reason, cycleWeek = null, target.sets)
        }
    }

    private suspend fun insertPlannedExercise(sessionId: Long, position: Int, planned: PlannedTargets) {
        val pe = planned.planExercise
        val sessionExerciseId = dao.insertSessionExercise(
            SessionExerciseEntity(
                sessionId = sessionId,
                exerciseId = pe.exerciseId,
                position = position,
                substitutedFromExerciseId = null,
                supersetGroup = pe.supersetGroup,
                notes = null,
                restSeconds = pe.restSeconds,
                planExerciseId = pe.id,
                progressionReason = planned.reason,
                cycleWeek = planned.cycleWeek,
            ),
        )
        dao.insertSets(planned.sets.mapIndexed { i, set -> newSet(sessionExerciseId, position = i, set) })
    }

    /** Working sets of the last two sessions with [exerciseId] that weren't lighter, most recent first. */
    private suspend fun recentHistory(exerciseId: String): List<List<LoggedSet>> =
        dao.getRecentWorkingSets(exerciseId, sessions = 2)
            .groupBy { it.sessionId }
            .values
            .map { sets -> sets.mapNotNull { it.set.toLift() } }
            .filter { it.isNotEmpty() }

    /** One past session of an exercise: its working sets, and whether it was a rough day. */
    private data class PastSession(val sets: List<LoggedSet>, val roughDay: Boolean)

    /** What a plan exercise's targets build on, newest first; [otherRepRange] when the newest was done for other reps. */
    private data class LiftHistory(val sessions: List<PastSession>, val otherRepRange: Boolean)

    /**
     * The last [sessions] sessions that weren't lighter behind each of [planned]'s targets, by its id;
     * empty ones left out. A heavy and a light day of one lift are judged apart: only work
     * done to the same targets counts, or all of the lift's work, whatever the program, when there is
     * none yet or it's behind the rest (back on a program from months ago).
     */
    private suspend fun recentHistoryFor(planned: List<PlanExerciseEntity>, sessions: Int): Map<Long, LiftHistory> {
        val ids = planned.map { it.exerciseId }.distinct()
        val refs = dao.getExerciseSessionRefs(ids).filter { !it.lighter }.groupBy { it.exerciseId }
        val wanted = planned.associate { pe ->
            val all = refs[pe.exerciseId].orEmpty()
            val sameTargets = all.filter { it.target == pe.toTarget() }
            val current = sameTargets.isNotEmpty() && sameTargets.first().startedAt >= all.first().startedAt - SAME_TARGETS_WINDOW
            pe.id to (if (current) sameTargets else all).groupBy { it.sessionId }.values.take(sessions)
        }
        val sessionIds = wanted.values.flatten().map { it.first().sessionId }.distinct()
        val sets = dao.getCompletedSets(sessionIds, ids).filter { it.set.setType != SetType.WARMUP }.groupBy { it.set.sessionExerciseId }
        return planned.associate { pe ->
            val past = wanted.getValue(pe.id)
            val lifted = past.mapNotNull { entries ->
                val lifts = entries.flatMap { sets[it.sessionExerciseId].orEmpty() }.mapNotNull { it.set.toLift() }
                val session = entries.first()
                if (lifts.isEmpty()) null else PastSession(lifts, isRoughDay(session.lighter, session.readiness, session.feel))
            }
            val newest = past.firstOrNull()?.first()?.target
            pe.id to LiftHistory(lifted, otherRepRange = past.isNotEmpty() && (newest?.repMin != pe.repMin || newest.repMax != pe.repMax))
        }
    }

    /**
     * Last session's working sets of each exercise (warm-ups left out), for the "previous"
     * column. Exercises with no history are absent from the map.
     */
    suspend fun previousSetsFor(exerciseIds: Set<String>): Map<String, List<PreviousSet>> =
        previousSetEntitiesFor(exerciseIds).mapValues { (_, sets) -> sets.filter { it.setType != SetType.WARMUP }.map { it.toPrevious() } }

    /**
     * The completed sets from the most recent finished session of each exercise, in logged order:
     * one it wasn't done lighter in, if there is any.
     */
    private suspend fun previousSetEntitiesFor(exerciseIds: Collection<String>): Map<String, List<SetEntryEntity>> {
        val ids = exerciseIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        val latest = dao.getExerciseSessionRefs(ids).groupBy { it.exerciseId }.mapValues { (_, refs) -> (refs.firstOrNull { !it.lighter } ?: refs.first()).sessionId }
        if (latest.isEmpty()) return emptyMap()
        val sets = dao.getCompletedSets(latest.values.distinct(), ids)
        return latest.mapValues { (exerciseId, sessionId) ->
            sets.filter { it.exerciseId == exerciseId && it.sessionId == sessionId }.map { it.set }
        }
    }

    /**
     * Swaps an exercise for another (busy or missing equipment). Remaining sets get a
     * weight from the substitute's own history, or one converted from the original's
     * (e.g. barbell → dumbbell), and warm-ups that lead up to it. Sets already ticked stay
     * with the original, and the substitute continues as a new exercise right after it.
     * [replaceInPlan] also changes the plan, so future sessions use the substitute.
     * [extended] is the longer warm-up ramp (see [addWarmUpSet]).
     */
    suspend fun swapExercise(sessionExerciseId: Long, newExerciseId: String, replaceInPlan: Boolean, extended: Boolean = false) = db.withTransaction {
        val current = dao.getSessionExercise(sessionExerciseId) ?: return@withTransaction
        if (current.exerciseId == newExerciseId) return@withTransaction
        val original = exerciseDao.getById(current.exerciseId)?.toModel() ?: return@withTransaction
        val replacement = exerciseDao.getById(newExerciseId)?.toModel() ?: return@withTransaction
        val prefs = preferences.preferences.first()
        val unit = prefs.weightUnit
        val deloadWeek = prefs.isDeload(clock.todayIn(TimeZone.currentSystemDefault()))

        val (done, todo) = dao.getSets(sessionExerciseId).partition { it.completedAt != null }
        val planned = current.planExerciseId?.let { planDao.getExercise(it) }
        // What a workout made easier asked for isn't stored, so there the swapped sets are converted back instead.
        val asPlanned = deloadWeek || dao.getSessionWithExercises(current.sessionId)?.session?.isDeload == false
        if (done.isEmpty() && asPlanned && planned?.planExercise?.exerciseId == newExerciseId) {
            restorePlanned(current, todo, planned, deloadWeek, unit)
            return@withTransaction
        }

        val (warmUps, working) = todo.partition { it.setType == SetType.WARMUP }
        val lastDone = done.lastOrNull { it.setType != SetType.WARMUP }
        val referenceKg = working.firstNotNullOfOrNull { it.weightKg } ?: lastDone?.weightKg
        val ownLast = recentHistory(newExerciseId).firstOrNull()
        val newWeightKg = ownLast?.mapNotNull { it.weightKg }?.maxOrNull()
            ?: referenceKg?.let { WeightConversion.convert(original, it, replacement, unit) }

        // The week of a 5/3/1 lift, like its AMRAP set below, belongs to the lift swapped away.
        val swapped = current.copy(
            exerciseId = newExerciseId,
            substitutedFromExerciseId = (current.substitutedFromExerciseId ?: current.exerciseId).takeIf { it != newExerciseId },
            progressionReason = null,
            cycleWeek = null,
        )
        val targetId = if (done.isEmpty()) {
            dao.updateSessionExercises(listOf(swapped))
            current.id
        } else {
            val later = dao.getSessionExercises(current.sessionId).filter { it.position > current.position }
            dao.updateSessionExercises(later.map { it.copy(position = it.position + 1) })
            // syncId null: a new row, which the insert trigger gives its own global id.
            dao.insertSessionExercise(swapped.copy(id = 0, syncId = null, position = current.position + 1, notes = null))
        }

        val ramp = newWeightKg?.let { WarmUps.generate(it, replacement, unit, extended) }.orEmpty()
        val newWarmUps = warmUps.zip(ramp) { set, target -> set.copy(weightKg = target.weightKg, reps = target.reps) }
        val remaining = working.ifEmpty { listOfNotNull(lastDone?.copy(id = 0, syncId = null, completedAt = null, notes = null)) }
        val newReps = repsWhenSwapped(original, replacement)?.first
        val newWorking = remaining.map { it.copy(weightKg = newWeightKg, reps = newReps ?: it.reps, isAmrap = false) }
        val moved = (newWarmUps + newWorking).mapIndexed { i, set -> set.copy(sessionExerciseId = targetId, position = i) }
        dao.updateSets(moved.filter { it.id != 0L })
        dao.insertSets(moved.filter { it.id == 0L })
        warmUps.drop(newWarmUps.size).forEach { dao.deleteSet(it.id) }

        if (replaceInPlan && planned != null) planDao.replaceExercise(planned.toModel().swappedFor(replacement, newWeightKg, unit))
    }

    /** Swapping back to the plan's own exercise before doing any set: it gets its planned sets again. */
    private suspend fun restorePlanned(current: SessionExerciseEntity, todo: List<SetEntryEntity>, own: PlanExerciseWithExercise, deloadWeek: Boolean, unit: WeightUnit) {
        val targets = plannedTargets(listOf(own), unit).single().let { if (deloadWeek) it.deloaded(unit) else it }
        dao.updateSessionExercises(
            listOf(
                current.copy(
                    exerciseId = own.exercise.id,
                    substitutedFromExerciseId = null,
                    progressionReason = targets.reason,
                    cycleWeek = targets.cycleWeek,
                ),
            ),
        )
        todo.forEach { dao.deleteSet(it.id) }
        dao.insertSets(targets.sets.mapIndexed { i, set -> newSet(current.id, i, set) })
    }

    /**
     * Appends exercises to the session. Sets are pre-filled from the last time each
     * exercise was done (same count, weight and reps), or [defaultSetCount] empty sets.
     */
    suspend fun addExercises(sessionId: Long, exerciseIds: List<String>, defaultSetCount: Int = 3) =
        db.withTransaction {
            var position = dao.nextExercisePosition(sessionId)
            val previousByExercise = previousSetEntitiesFor(exerciseIds)
            exerciseIds.forEach { exerciseId ->
                val sessionExerciseId = dao.insertSessionExercise(
                    SessionExerciseEntity(
                        sessionId = sessionId,
                        exerciseId = exerciseId,
                        position = position++,
                        substitutedFromExerciseId = null,
                        supersetGroup = null,
                        notes = null,
                    ),
                )
                val previous = previousByExercise[exerciseId].orEmpty()
                val sets = if (previous.isNotEmpty()) {
                    previous.mapIndexed { i, prev ->
                        newSet(sessionExerciseId, i, prev.weightKg, prev.reps, prev.setType)
                    }
                } else {
                    List(defaultSetCount) { i -> newSet(sessionExerciseId, i, null, null, SetType.WORKING) }
                }
                dao.insertSets(sets)
            }
        }

    suspend fun removeExercise(sessionExerciseId: Long) = db.withTransaction {
        val removed = dao.getSessionExercise(sessionExerciseId) ?: return@withTransaction
        dao.deleteSessionExercise(sessionExerciseId)
        renumberExercises(removed.sessionId)
    }

    suspend fun moveExercise(sessionExerciseId: Long, offset: Int) = db.withTransaction {
        val moving = dao.getSessionExercise(sessionExerciseId) ?: return@withTransaction
        val list = dao.getSessionExercises(moving.sessionId).toMutableList()
        val from = list.indexOfFirst { it.id == sessionExerciseId }
        val to = (from + offset).coerceIn(0, list.lastIndex)
        if (from == to) return@withTransaction
        list.add(to, list.removeAt(from))
        dao.updateSessionExercises(list.renumbered())
    }

    suspend fun setExerciseNotes(sessionExerciseId: Long, notes: String?) = updateExercise(sessionExerciseId) {
        it.copy(notes = notes?.takeIf(String::isNotBlank))
    }

    suspend fun setExerciseRest(sessionExerciseId: Long, restSeconds: Int) = updateExercise(sessionExerciseId) {
        it.copy(restSeconds = restSeconds.coerceIn(0, 60 * 10))
    }

    /**
     * Links this exercise with the next one into a superset (or extends the
     * group the next one is in). Rest only starts after the last exercise of a group.
     */
    suspend fun supersetWithNext(sessionExerciseId: Long) = db.withTransaction {
        val current = dao.getSessionExercise(sessionExerciseId) ?: return@withTransaction
        val list = dao.getSessionExercises(current.sessionId)
        val next = list.getOrNull(list.indexOfFirst { it.id == sessionExerciseId } + 1) ?: return@withTransaction
        val group = current.supersetGroup ?: next.supersetGroup ?: ((list.mapNotNull { it.supersetGroup }.maxOrNull() ?: 0) + 1)
        val oldNextGroup = next.supersetGroup
        dao.updateSessionExercises(
            list.map {
                when {
                    it.id == current.id || it.id == next.id -> it.copy(supersetGroup = group)
                    oldNextGroup != null && it.supersetGroup == oldNextGroup -> it.copy(supersetGroup = group)
                    else -> it
                }
            },
        )
    }

    suspend fun removeFromSuperset(sessionExerciseId: Long) = db.withTransaction {
        val current = dao.getSessionExercise(sessionExerciseId) ?: return@withTransaction
        val group = current.supersetGroup ?: return@withTransaction
        val members = dao.getSessionExercises(current.sessionId).filter { it.supersetGroup == group }
        // A group of two dissolves entirely; otherwise only this exercise leaves.
        val updated = if (members.size <= 2) members.map { it.copy(supersetGroup = null) }
        else listOf(current.copy(supersetGroup = null))
        dao.updateSessionExercises(updated)
    }

    /** Adds a set that copies the last set's weight, reps and type. */
    suspend fun addSet(sessionExerciseId: Long) = db.withTransaction {
        val sets = dao.getSets(sessionExerciseId)
        val last = sets.lastOrNull()
        dao.insertSets(
            listOf(
                newSet(
                    sessionExerciseId,
                    position = (last?.position ?: -1) + 1,
                    weightKg = last?.weightKg,
                    reps = last?.reps,
                    setType = last?.setType?.takeIf { it != SetType.WARMUP } ?: SetType.WORKING,
                ),
            ),
        )
    }

    /**
     * Adds one warm-up set after the warm-ups at the top: the next step of the ramp for the
     * first working set's weight, or the top step again once the ramp has run out. A set
     * marked as a warm-up further down by hand stays where it is and doesn't count.
     * Returns false when there's nothing to add (no weight set, or no ramp for it).
     */
    suspend fun addWarmUpSet(sessionExerciseId: Long, extended: Boolean): Boolean = db.withTransaction {
        val entry = dao.getSessionExercise(sessionExerciseId) ?: return@withTransaction false
        val sets = dao.getSets(sessionExerciseId).sortedBy { it.position }
        val leading = sets.takeWhile { it.setType == SetType.WARMUP }.size
        val workingKg = sets.firstOrNull { it.setType != SetType.WARMUP && it.weightKg != null }?.weightKg
            ?: return@withTransaction false
        val exercise = exerciseDao.getById(entry.exerciseId)?.toModel() ?: return@withTransaction false
        val unit = preferences.preferences.first().weightUnit
        val next = WarmUps.next(leading, workingKg, exercise, unit, extended) ?: return@withTransaction false
        val position = leading
        dao.updateSets(sets.filter { it.position >= position }.map { it.copy(position = it.position + 1) })
        dao.insertSets(listOf(newSet(sessionExerciseId, position, next.weightKg, next.reps, SetType.WARMUP)))
        true
    }

    /** Best results for [exerciseId] from sessions before [before]; the baseline for live PRs. */
    suspend fun bestsBefore(exerciseId: String, before: Instant): ExerciseBests =
        PersonalRecords.bests(
            dao.getWorkingSetsBefore(exerciseId, before).groupBy { it.sessionId }.values
                .map { sets -> sets.mapNotNull { it.set.toLift() } },
        )

    suspend fun deleteSet(setId: Long) = db.withTransaction {
        val set = dao.getSet(setId) ?: return@withTransaction
        dao.deleteSet(setId)
        // Only the sets after the deleted one move; the rest are left untouched.
        dao.updateSets(dao.getSets(set.sessionExerciseId).mapIndexedNotNull { i, s -> s.copy(position = i).takeIf { s.position != i } })
    }

    suspend fun updateSetValues(setId: Long, weightKg: Double?, reps: Int?, rir: Int?) = updateSet(setId) {
        it.copy(weightKg = weightKg, reps = reps, rir = rir)
    }

    /** One value typed on the keypad; the set's other values are left as they are in the database. */
    suspend fun setSetWeight(setId: Long, weightKg: Double?) = updateSet(setId) { it.copy(weightKg = weightKg) }
    suspend fun setSetReps(setId: Long, reps: Int?) = updateSet(setId) { it.copy(reps = reps) }
    suspend fun setSetRir(setId: Long, rir: Int?) = updateSet(setId) { it.copy(rir = rir) }

    suspend fun setSetType(setId: Long, type: SetType) = updateSet(setId) { it.copy(setType = type) }

    suspend fun setSetNotes(setId: Long, notes: String?) = updateSet(setId) {
        it.copy(notes = notes?.takeIf(String::isNotBlank))
    }

    /**
     * Ticks a set off (or un-ticks it). When ticking, later sets of the same exercise
     * inherit the weight or reps they lack, so the next set is usually one tap. Warm-ups
     * and working sets don't inherit from each other.
     * Returns true if the set is now completed.
     */
    suspend fun toggleSetCompleted(setId: Long): Boolean = db.withTransaction {
        val set = dao.getSet(setId) ?: return@withTransaction false
        if (set.completedAt != null) {
            dao.updateSets(listOf(set.copy(completedAt = null)))
            return@withTransaction false
        }
        val completed = set.copy(completedAt = clock.now())
        val following = dao.getSets(set.sessionExerciseId)
            .filter { it.position > set.position && it.completedAt == null && (it.setType == SetType.WARMUP) == (set.setType == SetType.WARMUP) }
            .mapNotNull { later -> later.copy(weightKg = later.weightKg ?: set.weightKg, reps = later.reps ?: set.reps).takeIf { it != later } }
        dao.updateSets(listOf(completed) + following)
        true
    }

    suspend fun setSessionNotes(sessionId: Long, notes: String?) =
        dao.updateSessionNotes(sessionId, notes?.takeIf(String::isNotBlank))

    /** How the finished session went, 1–5; null clears it. */
    suspend fun setSessionFeel(sessionId: Long, feel: Int?) = dao.updateSessionFeel(sessionId, feel?.coerceIn(1, 5))

    /** Session effort, 1–10; null clears it. */
    suspend fun setSessionEffort(sessionId: Long, effort: Int?) = dao.updateSessionEffort(sessionId, effort?.coerceIn(1, 10))

    /**
     * Ends the session, dropping sets that were never ticked and exercises left with no
     * sets, then records any personal records it set. A session already finished (a double
     * tap on Finish) is left as it is.
     */
    suspend fun finishWorkout(sessionId: Long) = db.withTransaction {
        if (dao.isSessionFinished(sessionId) != false) return@withTransaction
        dao.deleteIncompleteSets(sessionId)
        dao.deleteExercisesWithoutSets(sessionId)
        val now = clock.now()
        dao.endSession(sessionId, now)
        recordPersonalRecords(sessionId, now)
        advanceCycles(sessionId)
    }

    /**
     * Moves each 5/3/1 and Strength lift done in the session on to its next week (and training max), in the
     * plan, so every phone and the website see it. A lift made easier doesn't move, nor does one
     * swapped for another or one whose plan week changed while it was being done.
     */
    private suspend fun advanceCycles(sessionId: Long) {
        val session = dao.getSessionWithExercises(sessionId) ?: return
        val unit = preferences.preferences.first().weightUnit
        session.exercises.forEach { done ->
            val week = done.sessionExercise.cycleWeek ?: return@forEach
            val pe = done.planExercise ?: return@forEach
            val trainingMax = pe.trainingMaxKg ?: return@forEach
            if (done.sessionExercise.substitutedFromExerciseId != null || done.sessionExercise.progressionReason == ProgressionReason.DELOAD) return@forEach
            val exercise = done.exercise.toModel()
            val (nextMax, nextWeek) = if (pe.isWave) {
                val missedBefore = !isRoughDay(lighter = false, session.session.readiness, session.session.feel) &&
                    missedWeekBefore(pe, trainingMax, week, sessionId, exercise, unit)
                StrengthWave.advance(trainingMax, week, done.workedSets(), missedBefore, exercise, unit)
            } else {
                val amrapReps = done.sets.firstOrNull { it.isAmrap && it.completedAt != null }?.reps
                FiveThreeOne.advance(trainingMax, week, amrapReps, exercise, unit)
            }
            planDao.advanceCycle(pe.id, fromWeek = week, trainingMaxKg = nextMax, cycleWeek = nextWeek)
        }
    }

    /** Whether the time before [sessionId] was the same [week] of [pe]'s wave, done as planned and missed on a normal day. */
    private suspend fun missedWeekBefore(
        pe: PlanExerciseEntity, trainingMaxKg: Double, week: Int, sessionId: Long, exercise: Exercise, unit: WeightUnit,
    ): Boolean {
        val before = dao.getPlanExerciseBefore(pe.id, sessionId) ?: return false
        val entry = before.sessionExercise
        if (entry.cycleWeek != week || entry.exerciseId != pe.exerciseId || entry.progressionReason == ProgressionReason.DELOAD) return false
        val day = dao.getSessionWithExercises(entry.sessionId)?.session ?: return false
        return !isRoughDay(lighter = false, day.readiness, day.feel) &&
            StrengthWave.missed(trainingMaxKg, week, before.workedSets(), exercise, unit)
    }

    /** The working sets done, as [StrengthWave] reads them. */
    private fun SessionExerciseWithSets.workedSets(): List<SetTarget> =
        workingSets().filter { it.completedAt != null }.map { SetTarget(it.weightKg, it.reps ?: 0, it.isAmrap) }

    private suspend fun recordPersonalRecords(sessionId: Long, achievedAt: Instant) {
        val session = dao.getSessionWithExercises(sessionId) ?: return
        val byExercise = session.exercises.groupBy { it.exercise.id }
        // One query for every exercise's earlier working sets, instead of one per exercise.
        val previousByExercise = dao.getWorkingSetsBeforeFor(byExercise.keys.toList(), session.session.startedAt).groupBy { it.exerciseId }
        val records = byExercise.flatMap { (exerciseId, entries) ->
            val logged = entries.flatMap { it.sets }
                .filter { it.completedAt != null && it.setType != SetType.WARMUP }
                .mapNotNull { set -> set.reps?.let { reps -> LoggedSet(set.weightKg, reps, set.rir) } }
            val previous = previousByExercise[exerciseId].orEmpty()
                .groupBy { it.sessionId }.values
                .map { sets -> sets.mapNotNull { it.set.toLift() } }
            PersonalRecords.detect(logged, PersonalRecords.bests(previous), timed = exerciseId in TIMED_EXERCISE_IDS).map {
                PersonalRecordEntity(
                    exerciseId = exerciseId,
                    type = it.type,
                    value = it.value,
                    weightKg = it.weightKg,
                    reps = it.reps,
                    achievedAt = achievedAt,
                    sessionId = sessionId,
                )
            }
        }
        if (records.isNotEmpty()) dao.insertRecords(records)
    }

    /**
     * "Repeat this workout": starts an empty workout with the same exercises (or
     * returns the one in progress). Sets pre-fill from the latest time each was done.
     */
    suspend fun repeatWorkout(sessionId: Long): Long = db.withTransaction {
        dao.getActiveSession()?.let { return@withTransaction it.id }
        val source = dao.getSessionWithExercises(sessionId) ?: error("No session $sessionId")
        val newId = startEmptyWorkout()
        addExercises(newId, source.exercises.sortedBy { it.sessionExercise.position }.map { it.exercise.id }.distinct())
        newId
    }

    suspend fun discardWorkout(sessionId: Long) = dao.deleteSession(sessionId)

    /**
     * Deletes a finished workout and everything that came from it: its exercises and sets
     * (cascade), and the personal records set in it, since a record from a deleted workout
     * isn't real. A scheduled day that pointed to it is unlinked (foreign key SET NULL), so it
     * shows as not done again. The sync triggers record every deletion and the unlink, so the
     * backup, other phones and the website drop it too. Returns false, deleting nothing, for a
     * workout still in progress (that's [discardWorkout]) or one that no longer exists.
     */
    suspend fun deleteFinishedWorkout(sessionId: Long): Boolean = db.withTransaction {
        if (dao.isSessionFinished(sessionId) != true) return@withTransaction false
        dao.deleteSessionRecords(sessionId)
        dao.deleteSession(sessionId)
        true
    }

    // Read and write in one transaction, so a write in between (a tick, a sync) isn't undone.
    private suspend fun updateSet(setId: Long, change: (SetEntryEntity) -> SetEntryEntity) = db.withTransaction {
        val set = dao.getSet(setId) ?: return@withTransaction
        dao.updateSets(listOf(change(set)))
    }

    private suspend fun updateExercise(id: Long, change: (SessionExerciseEntity) -> SessionExerciseEntity) = db.withTransaction {
        val exercise = dao.getSessionExercise(id) ?: return@withTransaction
        dao.updateSessionExercises(listOf(change(exercise)))
    }

    private suspend fun renumberExercises(sessionId: Long) {
        dao.updateSessionExercises(dao.getSessionExercises(sessionId).renumbered())
    }

    /** Dense positions in list order; only the rows whose position changes are returned. */
    private fun List<SessionExerciseEntity>.renumbered(): List<SessionExerciseEntity> =
        mapIndexedNotNull { i, e -> e.copy(position = i).takeIf { e.position != i } }

    private fun newSet(sessionExerciseId: Long, position: Int, target: SetTarget) =
        newSet(sessionExerciseId, position, target.weightKg, target.reps, SetType.WORKING).copy(isAmrap = target.amrap)

    private fun newSet(sessionExerciseId: Long, position: Int, weightKg: Double?, reps: Int?, setType: SetType) =
        SetEntryEntity(
            sessionExerciseId = sessionExerciseId,
            position = position,
            weightKg = weightKg,
            reps = reps,
            rir = null,
            rpe = null,
            setType = setType,
            completedAt = null,
            notes = null,
        )
}

data class ActiveSession(val id: Long, val startedAt: Instant)

/** A logged set as history for progression, records and plateaus; null when it lifted nothing (no reps). */
internal fun SetEntryEntity.toLift(): LoggedSet? = reps?.takeIf { isLift(it) }?.let { LoggedSet(weightKg, it, rir) }

/** Work done to the same targets this long before a lift's latest session is still where the lifter is. */
private val SAME_TARGETS_WINDOW = 28.days

/** The sets of [week] for a lift with a training max: its Strength wave or 5/3/1. */
private fun PlanExerciseEntity.cycleSets(trainingMaxKg: Double, week: Int, exercise: Exercise, unit: WeightUnit): List<SetTarget> =
    if (isWave) StrengthWave.targets(trainingMaxKg, week, exercise, unit) else FiveThreeOne.targets(trainingMaxKg, week, exercise, unit)
