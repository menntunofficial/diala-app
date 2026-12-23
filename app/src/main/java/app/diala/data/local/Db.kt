package app.diala.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One work-SIM call-log row. Written here first; sent by the sync queue; never lost. */
@Entity(tableName = "calls", indices = [Index("sent"), Index("startedAt")])
data class CallEntity(
    @PrimaryKey val deviceCallId: String,
    val rowId: Long,
    val number: String,
    val direction: String,
    val subscriptionId: String?,
    val simSlot: Int?,
    val startedAt: Long,
    val duration: Int,
    val ringSeconds: Int?,
    val sent: Boolean = false,
    val callId: String? = null,
    val leadId: String? = null,
    val rejectedReason: String? = null,
    val outcomeLogged: Boolean = false,
    val deletedReported: Boolean = false,
    val missingFromLog: Boolean = false,
    val firstSeenAt: Long = System.currentTimeMillis(),
)

/** A dialer recording file the app found. state: pending | uploading | uploaded | unmatched | ignored | failed */
@Entity(tableName = "recordings", indices = [Index("state")])
data class RecordingEntity(
    @PrimaryKey val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val fileTimestamp: Long,
    val durationSeconds: Int?,
    val number: String?,
    val deviceCallId: String?,
    val state: String = "pending",
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val lastError: String? = null,
    val detectedAt: Long = System.currentTimeMillis(),
    val uploadedAt: Long? = null,
)

/** A user action waiting for the server (offline-first). Same Idempotency-Key on every retry. */
@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val method: String,
    val path: String,
    val body: String?,
    val idempotencyKey: String,
    val createdAt: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0,
    val lastError: String? = null,
    /** Local file to upload first (site-visit photo); its s3 key is put into the body. */
    val filePath: String? = null,
    val label: String? = null,
)

/** Last good response per screen, for offline viewing. */
@Entity(tableName = "cache")
data class CacheEntity(@PrimaryKey val key: String, val json: String, val savedAt: Long)

@Dao
interface CallDao {
    @Query("SELECT * FROM calls WHERE deviceCallId = :id") suspend fun get(id: String): CallEntity?
    @Query("SELECT * FROM calls WHERE callId = :callId LIMIT 1") suspend fun byCallId(callId: String): CallEntity?
    @Upsert suspend fun upsert(rows: List<CallEntity>)
    @Query("SELECT * FROM calls WHERE sent = 0 AND rejectedReason IS NULL ORDER BY startedAt LIMIT :limit")
    suspend fun unsent(limit: Int): List<CallEntity>
    @Query("SELECT COUNT(*) FROM calls WHERE sent = 0 AND rejectedReason IS NULL") fun unsentCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM calls WHERE sent = 0 AND rejectedReason IS NULL") suspend fun unsentNow(): Int
    @Query("SELECT * FROM calls WHERE startedAt BETWEEN :from AND :to AND rejectedReason IS NULL ORDER BY startedAt")
    suspend fun between(from: Long, to: Long): List<CallEntity>
    @Query("SELECT * FROM calls WHERE startedAt > :since AND deletedReported = 0") suspend fun trackedSince(since: Long): List<CallEntity>
    @Query("SELECT * FROM calls WHERE missingFromLog = 1 AND deletedReported = 0") suspend fun deletedToReport(): List<CallEntity>
    @Query("UPDATE calls SET deletedReported = 1 WHERE deviceCallId IN (:ids)") suspend fun markDeletedReported(ids: List<String>)
    @Query("UPDATE calls SET missingFromLog = 1 WHERE deviceCallId IN (:ids)") suspend fun markMissing(ids: List<String>)
    @Query("UPDATE calls SET outcomeLogged = 1 WHERE callId = :callId") suspend fun markOutcome(callId: String)
    @Query("""SELECT * FROM calls WHERE outcomeLogged = 0 AND callId IS NOT NULL AND startedAt > :since
              AND direction IN ('outgoing','incoming') ORDER BY startedAt DESC LIMIT 20""")
    fun pendingOutcomes(since: Long): Flow<List<CallEntity>>
    @Query("SELECT MAX(rowId) FROM calls") suspend fun maxRowId(): Long?
    @Query("DELETE FROM calls") suspend fun clear()
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings WHERE path = :path") suspend fun get(path: String): RecordingEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(r: RecordingEntity): Long
    @Upsert suspend fun upsert(r: RecordingEntity)
    @Query("SELECT * FROM recordings WHERE state IN ('pending','failed') AND nextAttemptAt <= :now ORDER BY fileTimestamp LIMIT 20")
    suspend fun due(now: Long): List<RecordingEntity>
    @Query("SELECT COUNT(*) FROM recordings WHERE state IN ('pending','failed','uploading')") fun pendingCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM recordings WHERE state IN ('pending','failed','uploading')") suspend fun pendingNow(): Int
    @Query("SELECT MIN(detectedAt) FROM recordings WHERE state IN ('pending','failed','uploading')") suspend fun oldestPending(): Long?
    @Query("SELECT COUNT(*) FROM recordings WHERE state = 'uploaded'") suspend fun uploadedCount(): Int
    @Query("DELETE FROM recordings WHERE state IN ('ignored','unmatched') AND detectedAt < :before") suspend fun prune(before: Long)
    @Query("DELETE FROM recordings") suspend fun clear()
}

@Dao
interface OutboxDao {
    @Insert suspend fun insert(e: OutboxEntity): Long
    @Query("SELECT * FROM outbox WHERE nextAttemptAt <= :now ORDER BY id LIMIT 50") suspend fun due(now: Long): List<OutboxEntity>
    @Query("SELECT * FROM outbox WHERE id = :id") suspend fun get(id: Long): OutboxEntity?
    @Upsert suspend fun update(e: OutboxEntity)
    @Query("DELETE FROM outbox WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT COUNT(*) FROM outbox") fun count(): Flow<Int>
    @Query("SELECT COUNT(*) FROM outbox") suspend fun countNow(): Int
    @Query("DELETE FROM outbox") suspend fun clear()
}

@Dao
interface CacheDao {
    @Query("SELECT * FROM cache WHERE `key` = :key") suspend fun get(key: String): CacheEntity?
    @Upsert suspend fun put(e: CacheEntity)
    @Query("DELETE FROM cache") suspend fun clear()
}

@Database(entities = [CallEntity::class, RecordingEntity::class, OutboxEntity::class, CacheEntity::class], version = 1, exportSchema = true)
abstract class AppDb : RoomDatabase() {
    abstract fun calls(): CallDao
    abstract fun recordings(): RecordingDao
    abstract fun outbox(): OutboxDao
    abstract fun cache(): CacheDao
}
