package app.obd2scan

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import java.io.File
import java.util.EnumMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class GpsSampleData(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double?,
    val speedMps: Double?,
    val bearingDeg: Double?,
    val accuracyM: Double?,
)

internal class TelemetryDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val appContext = context.applicationContext

    val databaseFile: File
        get() = appContext.getDatabasePath(DATABASE_NAME)

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS telemetry_sessions (
                id              TEXT PRIMARY KEY,
                device_name     TEXT,
                device_address  TEXT,
                ecu_id          TEXT,
                protocol        TEXT,
                simulated       INTEGER NOT NULL,
                started_at_ms   INTEGER NOT NULL,
                ended_at_ms     INTEGER,
                synced_at_ms    INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pid_samples (
                id              INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id      TEXT NOT NULL,
                timestamp_ms    INTEGER NOT NULL,
                pid_hex         TEXT NOT NULL,
                signal_name     TEXT NOT NULL,
                value           REAL NOT NULL,
                unit            TEXT NOT NULL,
                raw_hex         TEXT,
                synced_at_ms    INTEGER,
                FOREIGN KEY (session_id) REFERENCES telemetry_sessions(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_pid_samples_session_time
                ON pid_samples(session_id, timestamp_ms)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_pid_samples_unsynced
                ON pid_samples(synced_at_ms) WHERE synced_at_ms IS NULL
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS gps_samples (
                id              INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id      TEXT NOT NULL,
                timestamp_ms    INTEGER NOT NULL,
                latitude        REAL NOT NULL,
                longitude       REAL NOT NULL,
                altitude_m      REAL,
                speed_mps       REAL,
                bearing_deg     REAL,
                accuracy_m      REAL,
                synced_at_ms    INTEGER,
                FOREIGN KEY (session_id) REFERENCES telemetry_sessions(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_gps_samples_session_time
                ON gps_samples(session_id, timestamp_ms)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS telemetry_1hz (
                session_id      TEXT NOT NULL,
                second_epoch_s  INTEGER NOT NULL,
                rpm             REAL,
                speed_kmh       REAL,
                load_pct        REAL,
                tps_pct         REAL,
                advance_deg     REAL,
                coolant_c       REAL,
                intake_c        REAL,
                map_kpa         REAL,
                baro_kpa        REAL,
                stft_pct        REAL,
                ltft_pct        REAL,
                o2_pre_v        REAL,
                o2_post_v       REAL,
                lambda_target   REAL,
                module_v        REAL,
                fuel_level_pct  REAL,
                ethanol_pct     REAL,
                latitude        REAL,
                longitude       REAL,
                altitude_m      REAL,
                gps_speed_kmh   REAL,
                synced_at_ms    INTEGER,
                PRIMARY KEY (session_id, second_epoch_s),
                FOREIGN KEY (session_id) REFERENCES telemetry_sessions(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_telemetry_1hz_unsynced
                ON telemetry_1hz(synced_at_ms) WHERE synced_at_ms IS NULL
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    companion object {
        const val DATABASE_NAME = "obd2_telemetry.db"
        private const val DATABASE_VERSION = 2
    }
}

internal class TelemetryRecorder(
    context: Context,
    private val onWriteError: (Boolean) -> Unit = {},
) {
    private val helper = TelemetryDatabaseHelper(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<RecordEvent>(
        capacity = 4096,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private data class TimedDouble(val value: Double, val timestampMs: Long)

    private data class Snapshot1Hz(
        val sessionId: String,
        val secondEpochS: Long,
        val rpm: Double?,
        val speedKmh: Double?,
        val loadPct: Double?,
        val tpsPct: Double?,
        val advanceDeg: Double?,
        val coolantC: Double?,
        val intakeC: Double?,
        val mapKpa: Double?,
        val baroKpa: Double?,
        val stftPct: Double?,
        val ltftPct: Double?,
        val o2PreV: Double?,
        val o2PostV: Double?,
        val lambdaTarget: Double?,
        val moduleV: Double?,
        val fuelLevelPct: Double?,
        val ethanolPct: Double?,
        val latitude: Double?,
        val longitude: Double?,
        val altitudeM: Double?,
        val gpsSpeedKmh: Double?,
    )

    private sealed interface RecordEvent {
        data class StartSession(
            val id: String,
            val deviceName: String?,
            val deviceAddress: String?,
            val ecuId: String?,
            val protocol: String?,
            val simulated: Boolean,
            val startedAtMs: Long,
        ) : RecordEvent

        data class EndSession(val id: String, val endedAtMs: Long) : RecordEvent

        data class PidSample(
            val sessionId: String,
            val timestampMs: Long,
            val signal: Signal,
            val pid: Int,
            val value: Double,
            val rawHex: String?,
        ) : RecordEvent

        data class GpsSample(
            val sessionId: String,
            val gps: GpsSampleData,
        ) : RecordEvent

        data object Flush : RecordEvent
    }

    private val loop = scope.launch { processQueue() }

    fun startSession(
        id: String,
        deviceName: String?,
        deviceAddress: String?,
        ecuId: String?,
        protocol: String?,
        simulated: Boolean,
        startedAtMs: Long = System.currentTimeMillis(),
    ) {
        queue.trySend(
            RecordEvent.StartSession(
                id = id,
                deviceName = deviceName,
                deviceAddress = deviceAddress,
                ecuId = ecuId,
                protocol = protocol,
                simulated = simulated,
                startedAtMs = startedAtMs,
            ),
        )
    }

    fun recordSample(
        sessionId: String,
        signal: Signal,
        value: Double,
        rawHex: String?,
        timestampMs: Long = System.currentTimeMillis(),
        pid: Int = signal.pid,
    ) {
        queue.trySend(
            RecordEvent.PidSample(
                sessionId = sessionId,
                timestampMs = timestampMs,
                signal = signal,
                pid = pid,
                value = value,
                rawHex = rawHex,
            ),
        )
    }

    fun recordGps(
        sessionId: String,
        gps: GpsSampleData,
    ) {
        queue.trySend(RecordEvent.GpsSample(sessionId = sessionId, gps = gps))
    }

    fun endSession(id: String, endedAtMs: Long = System.currentTimeMillis()) {
        queue.trySend(RecordEvent.EndSession(id, endedAtMs))
    }

    fun flush() {
        queue.trySend(RecordEvent.Flush)
    }

    fun close() {
        queue.close()
    }

    /** Closes the queue, drains pending events (flush + WAL checkpoint) and waits for the writer loop. */
    suspend fun closeAndJoin(timeoutMs: Long) {
        queue.close()
        withTimeoutOrNull(timeoutMs) { loop.join() }
    }

    private suspend fun processQueue() {
        val pidBatch = ArrayList<RecordEvent.PidSample>(BATCH_SIZE)
        val gpsBatch = ArrayList<RecordEvent.GpsSample>(16)
        val snapshots = LinkedHashMap<Long, Snapshot1Hz>(16)
        val latestPids = EnumMap<Signal, TimedDouble>(Signal::class.java)
        var latestGps: GpsSampleData? = null
        var currentSessionId: String? = null
        var lastTickSecond = -1L

        fun captureSnapshot(sessionId: String, refTimestampMs: Long) {
            val sec = refTimestampMs / 1000L
            lastTickSecond = maxOf(lastTickSecond, sec)
            fun freshPid(signal: Signal): Double? {
                val entry = latestPids[signal] ?: return null
                return if (refTimestampMs - entry.timestampMs <= SNAPSHOT_STALE_MS) entry.value else null
            }
            val gps = latestGps?.takeIf { refTimestampMs - it.timestampMs <= SNAPSHOT_STALE_MS }
            snapshots[sec] = Snapshot1Hz(
                sessionId = sessionId,
                secondEpochS = sec,
                rpm = freshPid(Signal.RPM),
                speedKmh = freshPid(Signal.Speed),
                loadPct = freshPid(Signal.Load),
                tpsPct = freshPid(Signal.TPS),
                advanceDeg = freshPid(Signal.Advance),
                coolantC = freshPid(Signal.Coolant),
                intakeC = freshPid(Signal.Intake),
                mapKpa = freshPid(Signal.MAP),
                baroKpa = freshPid(Signal.Barometric),
                stftPct = freshPid(Signal.Stft),
                ltftPct = freshPid(Signal.Trim),
                o2PreV = freshPid(Signal.O2PreCat),
                o2PostV = freshPid(Signal.O2PostCat),
                lambdaTarget = freshPid(Signal.LambdaTarget),
                moduleV = freshPid(Signal.ModuleVoltage),
                fuelLevelPct = freshPid(Signal.FuelLevel),
                ethanolPct = freshPid(Signal.Ethanol),
                latitude = gps?.latitude,
                longitude = gps?.longitude,
                altitudeM = gps?.altitudeM,
                gpsSpeedKmh = gps?.speedMps?.let { it * 3.6 },
            )
        }

        try {
            while (true) {
                val hasPendingData = pidBatch.isNotEmpty() || gpsBatch.isNotEmpty() || snapshots.isNotEmpty()
                val waitWindow = hasPendingData || currentSessionId != null
                val received = if (!waitWindow) {
                    queue.receiveCatching()
                } else {
                    withTimeoutOrNull(FLUSH_INTERVAL_MS) {
                        queue.receiveCatching()
                    }
                }
                if (received != null && received.isClosed) {
                    flushAll(pidBatch, gpsBatch, snapshots)
                    break
                }
                val event = received?.getOrNull()

                if (event == null) {
                    val activeId = currentSessionId
                    if (activeId != null && (latestPids.isNotEmpty() || latestGps != null)) {
                        val nowMs = System.currentTimeMillis()
                        val nowSec = nowMs / 1000L
                        if (nowSec > lastTickSecond) {
                            captureSnapshot(activeId, nowMs)
                        }
                    }
                    flushAll(pidBatch, gpsBatch, snapshots)
                    continue
                }

                when (event) {
                    is RecordEvent.StartSession -> {
                        flushAll(pidBatch, gpsBatch, snapshots)
                        latestPids.clear()
                        latestGps = null
                        currentSessionId = event.id
                        lastTickSecond = -1L
                        writeStartSession(event)
                    }
                    is RecordEvent.EndSession -> {
                        flushAll(pidBatch, gpsBatch, snapshots)
                        if (currentSessionId == event.id) {
                            currentSessionId = null
                            latestPids.clear()
                            latestGps = null
                            lastTickSecond = -1L
                        }
                        writeEndSession(event)
                    }
                    is RecordEvent.PidSample -> {
                        pidBatch.add(event)
                        if (currentSessionId == event.sessionId) {
                            latestPids[event.signal] = TimedDouble(event.value, event.timestampMs)
                            captureSnapshot(event.sessionId, event.timestampMs)
                        }
                        if (pidBatch.size >= BATCH_SIZE) {
                            flushAll(pidBatch, gpsBatch, snapshots)
                        }
                    }
                    is RecordEvent.GpsSample -> {
                        gpsBatch.add(event)
                        if (currentSessionId == event.sessionId) {
                            latestGps = event.gps
                            captureSnapshot(event.sessionId, event.gps.timestampMs)
                        }
                        if (gpsBatch.size >= 8) {
                            flushAll(pidBatch, gpsBatch, snapshots)
                        }
                    }
                    RecordEvent.Flush -> flushAll(pidBatch, gpsBatch, snapshots)
                }
            }
        } finally {
            flushAll(pidBatch, gpsBatch, snapshots)
            runCatching {
                helper.writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
            runCatching { helper.close() }
            scope.cancel()
        }
    }

    private fun writeStartSession(event: RecordEvent.StartSession) {
        try {
            val db = helper.writableDatabase
            val values = ContentValues().apply {
                put("id", event.id)
                put("device_name", event.deviceName)
                put("device_address", event.deviceAddress)
                put("ecu_id", event.ecuId)
                put("protocol", event.protocol)
                put("simulated", if (event.simulated) 1 else 0)
                put("started_at_ms", event.startedAtMs)
            }
            db.insertWithOnConflict("telemetry_sessions", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            onWriteError(false)
        } catch (_: Exception) {
            onWriteError(true)
        }
    }

    private fun writeEndSession(event: RecordEvent.EndSession) {
        try {
            val db = helper.writableDatabase
            val values = ContentValues().apply {
                put("ended_at_ms", event.endedAtMs)
            }
            db.update("telemetry_sessions", values, "id = ?", arrayOf(event.id))
        } catch (_: Exception) {
            onWriteError(true)
        }
    }

    private fun flushAll(
        pidBatch: MutableList<RecordEvent.PidSample>,
        gpsBatch: MutableList<RecordEvent.GpsSample>,
        snapshots: LinkedHashMap<Long, Snapshot1Hz>,
    ) {
        if (pidBatch.isEmpty() && gpsBatch.isEmpty() && snapshots.isEmpty()) return
        try {
            val db = helper.writableDatabase
            db.beginTransactionNonExclusive()
            try {
                if (pidBatch.isNotEmpty()) {
                    val stmt = db.compileStatement(
                        """
                        INSERT INTO pid_samples (
                            session_id, timestamp_ms, pid_hex, signal_name, value, unit, raw_hex, synced_at_ms
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, NULL)
                        """.trimIndent(),
                    )
                    try {
                        for (sample in pidBatch) {
                            stmt.clearBindings()
                            stmt.bindString(1, sample.sessionId)
                            stmt.bindLong(2, sample.timestampMs)
                            stmt.bindString(3, sample.pid.toPidHex())
                            stmt.bindString(4, sample.signal.sqlName)
                            stmt.bindDouble(5, sample.value)
                            stmt.bindString(6, sample.signal.unit)
                            stmt.bindNullableString(7, sample.rawHex)
                            stmt.executeInsert()
                        }
                    } finally {
                        stmt.close()
                    }
                }

                if (gpsBatch.isNotEmpty()) {
                    val stmt = db.compileStatement(
                        """
                        INSERT INTO gps_samples (
                            session_id, timestamp_ms, latitude, longitude, altitude_m,
                            speed_mps, bearing_deg, accuracy_m, synced_at_ms
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL)
                        """.trimIndent(),
                    )
                    try {
                        for (entry in gpsBatch) {
                            val g = entry.gps
                            stmt.clearBindings()
                            stmt.bindString(1, entry.sessionId)
                            stmt.bindLong(2, g.timestampMs)
                            stmt.bindDouble(3, g.latitude)
                            stmt.bindDouble(4, g.longitude)
                            stmt.bindNullableDouble(5, g.altitudeM)
                            stmt.bindNullableDouble(6, g.speedMps)
                            stmt.bindNullableDouble(7, g.bearingDeg)
                            stmt.bindNullableDouble(8, g.accuracyM)
                            stmt.executeInsert()
                        }
                    } finally {
                        stmt.close()
                    }
                }

                if (snapshots.isNotEmpty()) {
                    val stmt = db.compileStatement(
                        """
                        INSERT OR REPLACE INTO telemetry_1hz (
                            session_id, second_epoch_s,
                            rpm, speed_kmh, load_pct, tps_pct, advance_deg,
                            coolant_c, intake_c, map_kpa, baro_kpa,
                            stft_pct, ltft_pct, o2_pre_v, o2_post_v, lambda_target,
                            module_v, fuel_level_pct, ethanol_pct,
                            latitude, longitude, altitude_m, gps_speed_kmh,
                            synced_at_ms
                        ) VALUES (
                            ?, ?,
                            ?, ?, ?, ?, ?,
                            ?, ?, ?, ?,
                            ?, ?, ?, ?, ?,
                            ?, ?, ?,
                            ?, ?, ?, ?,
                            NULL
                        )
                        """.trimIndent(),
                    )
                    try {
                        for (snap in snapshots.values) {
                            stmt.clearBindings()
                            stmt.bindString(1, snap.sessionId)
                            stmt.bindLong(2, snap.secondEpochS)
                            stmt.bindNullableDouble(3, snap.rpm)
                            stmt.bindNullableDouble(4, snap.speedKmh)
                            stmt.bindNullableDouble(5, snap.loadPct)
                            stmt.bindNullableDouble(6, snap.tpsPct)
                            stmt.bindNullableDouble(7, snap.advanceDeg)
                            stmt.bindNullableDouble(8, snap.coolantC)
                            stmt.bindNullableDouble(9, snap.intakeC)
                            stmt.bindNullableDouble(10, snap.mapKpa)
                            stmt.bindNullableDouble(11, snap.baroKpa)
                            stmt.bindNullableDouble(12, snap.stftPct)
                            stmt.bindNullableDouble(13, snap.ltftPct)
                            stmt.bindNullableDouble(14, snap.o2PreV)
                            stmt.bindNullableDouble(15, snap.o2PostV)
                            stmt.bindNullableDouble(16, snap.lambdaTarget)
                            stmt.bindNullableDouble(17, snap.moduleV)
                            stmt.bindNullableDouble(18, snap.fuelLevelPct)
                            stmt.bindNullableDouble(19, snap.ethanolPct)
                            stmt.bindNullableDouble(20, snap.latitude)
                            stmt.bindNullableDouble(21, snap.longitude)
                            stmt.bindNullableDouble(22, snap.altitudeM)
                            stmt.bindNullableDouble(23, snap.gpsSpeedKmh)
                            stmt.executeInsert()
                        }
                    } finally {
                        stmt.close()
                    }
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            onWriteError(false)
        } catch (_: Exception) {
            onWriteError(true)
        } finally {
            pidBatch.clear()
            gpsBatch.clear()
            snapshots.clear()
        }
    }

    private fun SQLiteStatement.bindNullableDouble(index: Int, value: Double?) {
        if (value != null && !value.isNaN() && !value.isInfinite()) {
            bindDouble(index, value)
        } else {
            bindNull(index)
        }
    }

    private fun SQLiteStatement.bindNullableString(index: Int, value: String?) {
        if (value != null) {
            bindString(index, value)
        } else {
            bindNull(index)
        }
    }

    private companion object {
        const val BATCH_SIZE = 40
        const val FLUSH_INTERVAL_MS = 500L
        const val SNAPSHOT_STALE_MS = 15_000L
    }
}
