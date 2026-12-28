package com.viktorolsson.spotter.core.data.repository

import com.viktorolsson.spotter.core.data.db.dao.ScheduleDao
import com.viktorolsson.spotter.core.data.db.entity.ScheduledSessionRow
import com.viktorolsson.spotter.core.model.ScheduledWorkout
import com.viktorolsson.spotter.core.model.SessionSteer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** Workouts planned on dates (made on the website's calendar and synced here). */
class ScheduleRepository(
    private val dao: ScheduleDao,
    private val workouts: WorkoutRepository,
    private val clock: Clock,
) {
    /** Scheduled workouts from today through the next [days] - 1 days. */
    // [today] is the phone's date, as on the Today screen; in UTC it's still yesterday after midnight here.
    fun observeUpcoming(today: LocalDate = clock.todayIn(TimeZone.currentSystemDefault()), days: Long = 7): Flow<List<ScheduledWorkout>> {
        return dao.observeRange(today, today.plus(days - 1, DateTimeUnit.DAY)).map { rows -> rows.map(ScheduledSessionRow::toModel) }
    }

    /**
     * Starts the scheduled workout (its plan day, or an empty workout) and links it, so the
     * entry shows as done here and on the website. A workout already in progress is
     * returned instead, as everywhere else. [readiness] and [steer] come from the check-in.
     */
    suspend fun start(scheduled: ScheduledWorkout, readiness: Int? = null, steer: SessionSteer? = null): Long {
        workouts.observeActiveSession().first()?.let { return it.id }
        val planDayId = dao.getPlanDayId(scheduled.id)
        val sessionId = if (planDayId != null) workouts.startPlannedWorkout(planDayId, readiness, steer) else workouts.startEmptyWorkout(readiness)
        dao.setSession(scheduled.id, sessionId)
        return sessionId
    }
}

private fun ScheduledSessionRow.toModel() = ScheduledWorkout(
    id = id,
    date = date,
    planDayId = planDayId,
    planDayName = planDayName,
    notes = notes,
    sessionId = sessionId,
    done = done,
)
