package com.viktorolsson.spotter.core.data.db

import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.TypeConverters
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import com.viktorolsson.spotter.core.data.db.dao.ExerciseDao
import com.viktorolsson.spotter.core.data.db.dao.HealthExportDao
import com.viktorolsson.spotter.core.data.db.dao.PlanDao
import com.viktorolsson.spotter.core.data.db.dao.RecommendationDao
import com.viktorolsson.spotter.core.data.db.dao.ScheduleDao
import com.viktorolsson.spotter.core.data.db.dao.UserProfileDao
import com.viktorolsson.spotter.core.data.db.dao.WorkoutDao
import com.viktorolsson.spotter.core.data.db.entity.BodyWeightEntryEntity
import com.viktorolsson.spotter.core.data.db.entity.ExerciseEntity
import com.viktorolsson.spotter.core.data.db.entity.ExerciseSimilarityEntity
import com.viktorolsson.spotter.core.data.db.entity.HealthExportEntity
import com.viktorolsson.spotter.core.data.db.entity.PersonalRecordEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanDayEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanEntity
import com.viktorolsson.spotter.core.data.db.entity.PlanExerciseEntity
import com.viktorolsson.spotter.core.data.db.entity.RecommendationEntity
import com.viktorolsson.spotter.core.data.db.entity.ScheduledSessionEntity
import com.viktorolsson.spotter.core.data.db.entity.SessionExerciseEntity
import com.viktorolsson.spotter.core.data.db.entity.SetEntryEntity
import com.viktorolsson.spotter.core.data.db.entity.SyncStateEntity
import com.viktorolsson.spotter.core.data.db.entity.SyncTombstoneEntity
import com.viktorolsson.spotter.core.data.db.entity.UserProfileEntity
import com.viktorolsson.spotter.core.data.db.entity.WorkoutSessionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * Schema changes must bump [version] and add a migration (auto or manual); the
 * exported JSON in `core/data/schemas` is what migration tests run against.
 */
@Database(
    version = 13,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), // session_exercise.restSeconds
        AutoMigration(from = 2, to = 3), // plan_exercise.startingWeightKg, session_exercise.planExerciseId
        AutoMigration(from = 3, to = 4), // session_exercise.progressionReason
        AutoMigration(from = 4, to = 5), // workout_session.isDeload, recommendation.resolvedAt/dedupKey
        AutoMigration(from = 6, to = 7, spec = SyncSchema.TriggerSpec::class), // scheduled_session (+ its sync triggers)
        AutoMigration(from = 7, to = 8, spec = SyncSchema.TriggerSpec::class), // updatedAt/deletedAt/achievedAt/endedAt indices
        AutoMigration(from = 8, to = 9, spec = SyncSchema.TriggerSpec::class), // workout_session.readiness/feel
        AutoMigration(from = 9, to = 10, spec = SyncSchema.TriggerSpec::class), // 5/3/1: plan_exercise.trainingMaxKg/cycleWeek, session_exercise.cycleWeek, set_entry.isAmrap
        AutoMigration(from = 10, to = 11, spec = SyncSchema.TriggerSpec::class), // user_profile.showLevels
        AutoMigration(from = 11, to = 12, spec = SyncSchema.TriggerSpec::class), // health_export (this phone only, not synced)
        AutoMigration(from = 12, to = 13, spec = SyncSchema.TriggerSpec::class), // plan_exercise.isWave
    ],
    entities = [
        UserProfileEntity::class,
        BodyWeightEntryEntity::class,
        ExerciseEntity::class,
        ExerciseSimilarityEntity::class,
        PlanEntity::class,
        PlanDayEntity::class,
        PlanExerciseEntity::class,
        WorkoutSessionEntity::class,
        SessionExerciseEntity::class,
        SetEntryEntity::class,
        PersonalRecordEntity::class,
        RecommendationEntity::class,
        ScheduledSessionEntity::class,
        SyncTombstoneEntity::class,
        SyncStateEntity::class,
        HealthExportEntity::class,
    ],
)
@TypeConverters(Converters::class)
@ConstructedBy(SpotterDatabaseConstructor::class)
abstract class SpotterDatabase : RoomDatabase() {
    abstract fun exerciseDao(): ExerciseDao
    abstract fun userProfileDao(): UserProfileDao
    abstract fun workoutDao(): WorkoutDao
    abstract fun planDao(): PlanDao
    abstract fun recommendationDao(): RecommendationDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun healthExportDao(): HealthExportDao

    companion object {
        const val NAME = "spotter.db"

        /**
         * Migrations, sync triggers and the SQLite driver; used for the app database and in tests.
         * Android passes `AndroidSQLiteDriver` (the system SQLite, same file as before), iOS
         * `BundledSQLiteDriver`.
         */
        fun <T : SpotterDatabase> configure(builder: Builder<T>, driver: SQLiteDriver): Builder<T> = builder
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(SyncSchema.MIGRATION_5_6)
            .addCallback(
                object : Callback() {
                    // Triggers are installed when the database is created and after every
                    // migration (see TriggerSpec), not on every open.
                    override fun onCreate(connection: SQLiteConnection) = SyncSchema.createTriggers(connection)

                    // Safety net: one cheap sqlite_master count; the 36 CREATE TRIGGER
                    // statements only run if some trigger has gone missing.
                    override fun onOpen(connection: SQLiteConnection) {
                        if (!SyncSchema.triggersInstalled(connection)) SyncSchema.createTriggers(connection)
                    }
                },
            )
    }
}

/** Room generates the actual implementation for each platform. */
@Suppress("KotlinNoActualForExpect")
expect object SpotterDatabaseConstructor : RoomDatabaseConstructor<SpotterDatabase> {
    override fun initialize(): SpotterDatabase
}
