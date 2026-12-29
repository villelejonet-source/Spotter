package com.viktorolsson.spotter.core.data.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.viktorolsson.spotter.core.data.logWarn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where sync left off, per signed-in user. */
data class SyncCursor(
    val userId: String? = null,
    /** Server timestamp of the last row pulled; null before the first pull. */
    val pulledUpTo: String? = null,
    /** Local changes after this time (ms) haven't been pushed yet. */
    val pushedUpTo: Long = 0,
    /** Last successful sync (ms), 0 if never. */
    val lastSyncedAt: Long = 0,
    /** The exercise catalog version the last pull was stored with. */
    val pulledWithCatalog: Int = 0,
    /** A restore has started and hasn't finished yet: the next sync carries on with it. */
    val restoring: Boolean = false,
    /** That restore hasn't cleared this phone's own data yet. Once it has, what's here is kept. */
    val wipePending: Boolean = false,
    /** When the server last lost or rolled back rows, as of the last sync ([SyncRemote.checkIn]); null if never. */
    val restoredAt: String? = null,
)

class SyncCursorStore(private val dataStore: DataStore<Preferences>) {
    val cursor: Flow<SyncCursor> = dataStore.data.map { p ->
        SyncCursor(p[USER], p[PULLED], p[PUSHED] ?: 0, p[LAST] ?: 0, p[CATALOG] ?: 0, p[RESTORING] ?: false, p[WIPE_PENDING] ?: false, p[RESTORED_AT])
    }

    suspend fun get(): SyncCursor = cursor.first()

    suspend fun save(cursor: SyncCursor) {
        dataStore.edit { p ->
            cursor.userId?.let { p[USER] = it } ?: p.remove(USER)
            cursor.pulledUpTo?.let { p[PULLED] = it } ?: p.remove(PULLED)
            p[PUSHED] = cursor.pushedUpTo
            p[LAST] = cursor.lastSyncedAt
            p[CATALOG] = cursor.pulledWithCatalog
            p[RESTORING] = cursor.restoring
            p[WIPE_PENDING] = cursor.wipePending
            cursor.restoredAt?.let { p[RESTORED_AT] = it } ?: p.remove(RESTORED_AT)
        }
    }

    suspend fun clear() = save(SyncCursor())

    private companion object {
        val USER = stringPreferencesKey("sync_user_id")
        val PULLED = stringPreferencesKey("sync_pulled_up_to")
        val PUSHED = longPreferencesKey("sync_pushed_up_to")
        val LAST = longPreferencesKey("sync_last_synced_at")
        val CATALOG = intPreferencesKey("sync_pulled_with_catalog")
        val RESTORING = booleanPreferencesKey("sync_restoring")
        val WIPE_PENDING = booleanPreferencesKey("sync_wipe_pending")
        val RESTORED_AT = stringPreferencesKey("sync_restored_at")
    }
}

sealed interface SyncOutcome {
    /** [pushed]: local changes sent for the first time (repeats from the overlap aren't counted). */
    data class Done(val pulled: Int, val pushed: Int) : SyncOutcome
    /**
     * Ask before going on: this phone has its own data and so does the backup, or the
     * backup is empty and the sign-in came from an emailed link ([fromLink]), so the data
     * must not be uploaded to an account the user hasn't confirmed.
     */
    data class NeedsChoice(val fromLink: Boolean = false) : SyncOutcome
}

/**
 * One sync run: pull everything newer than the cursor and apply it (last-write-wins),
 * then push local changes. Pulls first, so a phone that's been offline doesn't
 * overwrite newer edits from another phone.
 */
class SyncEngine(
    private val store: LocalSyncStore,
    private val remote: SyncRemote,
    private val cursors: SyncCursorStore,
    private val clock: Clock,
    /** The exercise catalog version this install has applied (ExerciseSeeder). */
    private val catalogVersion: suspend () -> Int = { 0 },
    /** Rows per pull request and push batch. */
    private val pageSize: Int = PAGE,
    /** What this install reports after each sync; null reports nothing. */
    private val device: suspend () -> DeviceCheckIn? = { null },
) {
    /**
     * [fromLink]: the session came from a tapped email link rather than typed
     * credentials. The first sync then never uploads this phone's data to an empty
     * account without an explicit [choice] (any choice means "go ahead").
     */
    suspend fun sync(userId: String, requested: FirstSyncChoice? = null, fromLink: Boolean = false): SyncOutcome {
        var cursor = cursors.get().takeIf { it.userId == userId } ?: SyncCursor(userId = userId)
        // A restore that stopped partway carries on without asking again.
        val choice = if (cursor.restoring) FirstSyncChoice.USE_BACKUP else requested
        val firstSync = cursor.lastSyncedAt == 0L
        // A pulled row using an exercise this phone's catalog didn't have yet was skipped
        // (LocalSyncStore). Once a newer catalog is in, pull everything again to fetch it;
        // rows already here are left alone (last-write-wins).
        val catalog = catalogVersion()
        if (cursor.pulledWithCatalog < catalog) cursor = cursor.copy(pulledUpTo = null)

        if (firstSync) {
            val backupExists = remote.hasRows(userId)
            val phoneHasData = store.hasLocalData()
            when {
                // Carrying on: what's here came from the backup, or was logged since.
                cursor.restoring && !cursor.wipePending -> Unit
                backupExists && phoneHasData && choice == null -> return SyncOutcome.NeedsChoice(fromLink = false)
                !backupExists && phoneHasData && fromLink && choice == null -> return SyncOutcome.NeedsChoice(fromLink = true)
                // Restore: drop this phone's own data first (often just a fresh onboarding plan).
                backupExists && (!phoneHasData || choice == FirstSyncChoice.USE_BACKUP) -> {
                    // Marked before the wipe, so nothing watching the data (HealthRepository)
                    // takes the emptied tables for the person deleting everything.
                    cursors.save(cursor.copy(restoring = true, wipePending = true))
                    store.wipe()
                    cursors.save(cursor.copy(restoring = true, wipePending = false))
                }
            }
            // Everything local counts as unpushed the first time.
            cursor = cursor.copy(pushedUpTo = 0, pulledUpTo = null)
        }

        // Pull page by page, applying each as it arrives so a large backup never sits in
        // memory. Rows whose parent is in a later page are retried once the pull is done.
        val since = cursor.pulledUpTo?.let(::withOverlap)
        var after: PageKey? = null
        var pulled = 0
        var newestServerTime: Instant? = null
        var newPulledUpTo = cursor.pulledUpTo
        val deferred = mutableListOf<SyncRow>()
        while (true) {
            val page = remote.pull(userId, since, after, pageSize)
            pulled += page.size
            page.forEach { row ->
                val at = parse(row.serverUpdatedAt)
                if (newestServerTime == null || at > newestServerTime) {
                    newestServerTime = at
                    newPulledUpTo = row.serverUpdatedAt
                }
            }
            deferred += store.applyAll(page.map { it.toSyncRow() }).deferred
            if (page.size < pageSize) break
            after = page.last().let { PageKey(it.serverUpdatedAt, it.syncId) }
        }
        if (deferred.isNotEmpty()) {
            // A row whose parent still isn't here after every page was deleted elsewhere (or
            // pushed without it). One that only refers to it (a workout done on a plan day the
            // website deleted) is kept, unlinked; one that belongs to it can't be stored.
            val dropped = store.applyAll(deferred, unlinkMissing = true).deferred
            if (dropped.isNotEmpty()) {
                logWarn(TAG, "Dropped ${dropped.size} pulled rows with no parent: ${dropped.groupingBy { it.tableName }.eachCount()}")
            }
        }

        // Push: anything changed locally since the last push (rows just pulled are skipped
        // by the server, which only keeps strictly newer versions). The last few seconds
        // before that push are sent again: a change stamped then but not in what it read
        // (same millisecond, or committed while it was reading) would otherwise never go.
        // The server ignores the repeats.
        val pushStartedAt = clock.now().toEpochMilliseconds()
        val changes = store.changesSince(cursor.pushedUpTo - PUSH_OVERLAP_MS)
        changes.chunked(pageSize).forEach { remote.push(it) }

        // Rows stamped a little ahead of the clock (the update trigger adds 1 ms to a row
        // changed twice in one millisecond) are behind the cursor too, so they aren't new next time.
        val pushedUpTo = maxOf(pushStartedAt, changes.maxOfOrNull { it.updatedAt } ?: 0)
        val synced = SyncCursor(userId, newPulledUpTo, pushedUpTo, clock.now().toEpochMilliseconds(), catalog, restoredAt = cursor.restoredAt)
        cursors.save(synced)
        val restoredAt = checkIn()
        if (restoredAt != null && restoredAt != synced.restoredAt) {
            if (firstSync) {
                cursors.save(synced.copy(restoredAt = restoredAt))
            } else {
                // The server lost rows this phone had already sent: compare everything again.
                cursors.save(synced.copy(pulledUpTo = null, pushedUpTo = 0, restoredAt = restoredAt))
                return sync(userId)
            }
        }
        return SyncOutcome.Done(pulled = pulled, pushed = changes.count { it.updatedAt > cursor.pushedUpTo })
    }

    /**
     * Tells the server which versions this install runs, and asks when it last lost rows. Best
     * effort: the sync already succeeded, so a failure here (offline, a server without
     * `check_in_device`) is dropped and the next sync tries again.
     */
    private suspend fun checkIn(): String? = try {
        device()?.let { remote.checkIn(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null // Dropped on purpose, see above.
    }

    /** Re-reads a couple of minutes back, so rows committed slightly out of order aren't missed. */
    private fun withOverlap(serverTime: String): String = (parse(serverTime) - 120.seconds).toString()

    private fun parse(serverTime: String): Instant = Instant.parse(serverTime)

    companion object {
        const val PAGE = 500
        const val PUSH_OVERLAP_MS = 10_000L
        const val TAG = "SpotterSync"
    }
}
