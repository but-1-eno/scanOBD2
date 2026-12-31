package app.obd2scan

import java.util.Locale
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val DEFAULT_SHIFT_LIGHT_RPM = 5800
internal const val KPA_PER_ATM = 101.325
private const val SHIFT_INPUT_AGE_MS = 1_800L

internal fun kpaToAtm(kPa: Double): Double = kPa / KPA_PER_ATM

internal fun barometricAltitudeMeters(kPa: Double): Int =
    (44330.0 * (1.0 - (kPa / KPA_PER_ATM).coerceAtLeast(0.01).pow(0.190295))).roundToInt()

internal fun elmProtocolDescription(protocol: String?): String = when (protocol?.trim()) {
    "1" -> "1 · SAE J1850 PWM"
    "2" -> "2 · SAE J1850 VPW"
    "3" -> "3 · ISO 9141-2"
    "4" -> "4 · ISO 14230 KWP (5 baud)"
    "5" -> "5 · ISO 14230 KWP (fast)"
    "6" -> "6 · ISO 15765-4 CAN (11b/500k)"
    "7" -> "7 · ISO 15765-4 CAN (29b/500k)"
    "8" -> "8 · ISO 15765-4 CAN (11b/250k)"
    "9" -> "9 · ISO 15765-4 CAN (29b/250k)"
    null, "" -> "—"
    else -> protocol
}

internal fun targetPollingRateHz(signals: Iterable<Signal>): Double =
    round(signals.sumOf { 1000.0 / it.periodMs } * 10.0) / 10.0

internal fun Int.toPidHex(): String = "%02X".format(Locale.US, this)

internal fun isDataPid(pid: Int): Boolean = pid in 1..255 && pid % 0x20 != 0

internal fun parsePid(input: String): Int? {
    val hex = input.trim().uppercase(Locale.US).removePrefix("0X")
    val digits = if (hex.length == 4 && hex.startsWith("01")) hex.drop(2) else hex
    return digits.takeIf { it.length in 1..2 && it.all { digit -> digit in '0'..'9' || digit in 'A'..'F' } }
        ?.toIntOrNull(16)?.takeIf(::isDataPid)
}

internal fun pollingPids(advertised: Set<Int>, overrides: Map<Signal, Int>): Map<Signal, Int> = buildMap {
    for (signal in Signal.entries) {
        val pid = overrides[signal] ?: signal.pid
        if (signal in overrides || pid in advertised) put(signal, pid)
    }
    if (Signal.LambdaVoltage !in overrides && Signal.LambdaCurrent in this) {
        remove(Signal.LambdaVoltage)
    } else if (Signal.LambdaVoltage in overrides && Signal.LambdaCurrent !in overrides && Signal.LambdaVoltage in this) {
        remove(Signal.LambdaCurrent)
    }
}

internal enum class Signal(
    val pid: Int,
    val bytes: Int,
    val periodMs: Long,
    val unit: String,
    val sqlName: String,
) {
    RPM(0x0C, 2, 160, "RPM", "RPM"),
    Speed(0x0D, 1, 350, "km/h", "SPEED"),
    ActualGear(0xA4, 4, 350, "gear", "ACTUAL_GEAR"),
    FuelRate(0x5E, 2, 650, "L/h", "FUEL_RATE"),
    Advance(0x0E, 1, 350, "deg", "ADVANCE"),
    Load(0x04, 1, 450, "%", "LOAD"),
    LambdaVoltage(0x24, 4, 550, "lambda", "LAMBDA_VOLTAGE"),
    LambdaCurrent(0x34, 4, 550, "lambda", "LAMBDA_CURRENT"),
    LambdaTarget(0x44, 2, 950, "lambda", "LAMBDA_TARGET"),
    Coolant(0x05, 1, 2400, "C", "COOLANT"),
    Intake(0x0F, 1, 2400, "C", "INTAKE"),
    AmbientTemp(0x46, 1, 4000, "C", "AMBIENT_TEMP"),
    Trim(0x07, 1, 1800, "%", "LTFT"),
    Stft(0x06, 1, 450, "%", "STFT"),
    MAP(0x0B, 1, 400, "kPa", "MAP"),
    TPS(0x11, 1, 280, "%", "TPS"),
    O2PreCat(0x14, 2, 400, "V", "O2_PRE_CAT"),
    O2PostCat(0x15, 2, 700, "V", "O2_POST_CAT"),
    FuelLevel(0x2F, 1, 4000, "%", "FUEL_LEVEL"),
    Barometric(0x33, 1, 5000, "kPa", "BAROMETRIC"),
    ModuleVoltage(0x42, 2, 2000, "V", "MODULE_VOLTAGE"),
    Ethanol(0x52, 1, 5000, "%", "ETHANOL");

    fun decode(payload: ByteArray): Double? {
        if (payload.size != bytes) return null
        val a = payload[0].toInt() and 255
        val ab = if (bytes > 1) a * 256 + (payload[1].toInt() and 255) else 0
        return when (this) {
            RPM -> ab / 4.0
            Speed, MAP, Barometric -> a.toDouble()
            // A0 announces gear status; B7..B4 report the actual gear (zero is neutral).
            ActualGear -> if ((a and 1) != 0) ((payload[1].toInt() and 0xF0) shr 4).toDouble() else null
            FuelRate -> ab / 20.0
            Advance -> a / 2.0 - 64.0
            Load, TPS, FuelLevel, Ethanol -> a * 100.0 / 255.0
            LambdaVoltage, LambdaCurrent, LambdaTarget -> ab / 32768.0
            Coolant, Intake, AmbientTemp -> a - 40.0
            Trim, Stft -> (a - 128) * 100.0 / 128.0
            O2PreCat, O2PostCat -> a / 200.0
            ModuleVoltage -> ab / 1000.0
        }
    }
}

internal data class Reading(
    val number: Double,
    val timeMs: Long,
    val rawHex: String? = null,
    val pid: Int? = null,
)

internal data class ThroughputSnapshot(
    val actualRateHz: Double,
    val avgLatencyMs: Double,
    val minLatencyMs: Long,
    val lastLatencyMs: Long,
)

internal class ThroughputTracker(private val windowMs: Long = 2500L) {
    private data class SampleTiming(val timeMs: Long, val latencyMs: Long)

    private val recent = ArrayDeque<SampleTiming>()
    private var minObservedMs: Long? = null
    private var lastPublishedAtMs: Long = 0L

    fun reset() {
        recent.clear()
        minObservedMs = null
        lastPublishedAtMs = 0L
    }

    fun record(nowMs: Long, latencyMs: Long, forcePublish: Boolean = false): ThroughputSnapshot? {
        val cleanLatency = latencyMs.coerceAtLeast(1L)
        recent.addLast(SampleTiming(nowMs, cleanLatency))
        while (recent.isNotEmpty() && nowMs - recent.first().timeMs > windowMs) {
            recent.removeFirst()
        }
        val minLat = minObservedMs?.let { minOf(it, cleanLatency) } ?: cleanLatency
        minObservedMs = minLat

        if (!forcePublish && lastPublishedAtMs != 0L && nowMs - lastPublishedAtMs < PUBLISH_INTERVAL_MS) {
            return null
        }
        lastPublishedAtMs = nowMs

        val count = recent.size
        val avgMs = recent.sumOf { it.latencyMs }.toDouble() / count
        val effectiveWindowSec = if (count >= 2) {
            ((nowMs - recent.first().timeMs).coerceAtLeast(0L) + recent.first().latencyMs) / 1000.0
        } else {
            cleanLatency / 1000.0
        }
        val rateHz = if (effectiveWindowSec > 0.0) count / effectiveWindowSec else 0.0

        return ThroughputSnapshot(
            actualRateHz = round(rateHz * 10.0) / 10.0,
            avgLatencyMs = round(avgMs * 10.0) / 10.0,
            minLatencyMs = minLat,
            lastLatencyMs = cleanLatency,
        )
    }

    private companion object {
        const val PUBLISH_INTERVAL_MS = 500L
    }
}

internal data class HudState(
    val mode: Mode = Mode.Simulation,
    val message: String? = null,
    val ecu: String? = null,
    val protocol: String? = null,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val adapterVersion: String? = null,
    val supportedPidCount: Int = 0,
    val activePidCount: Int = 0,
    val pidOverrides: Map<Signal, Int> = emptyMap(),
    val advertisedPids: Set<Int> = emptySet(),
    val polledPids: Map<Signal, Int> = emptyMap(),
    val scanningPids: Boolean = false,
    val pidScanFailed: Boolean = false,
    val targetRateHz: Double = 0.0,
    val actualRateHz: Double? = null,
    val avgLatencyMs: Double? = null,
    val minLatencyMs: Long? = null,
    val lastLatencyMs: Long? = null,
    val values: Map<Signal, Double> = emptyMap(),
    val advanceMin: Double? = null,
    val advanceMax: Double? = null,
    val instant: Double? = null,
    val average: Double? = null,
    val isRecording: Boolean = true,
    val recordingError: Boolean = false,
    val shiftLightRpm: Int = DEFAULT_SHIFT_LIGHT_RPM,
    val backgroundHex: String = ThemePreset.Carbon.hex,
    val strongBorders: Boolean = false,
    val verticalRpmLayout: Boolean = false,
    val splashProgress: Float = 0f,
    val splashFallback: Boolean = false,
    val splashStatus: String = "Iniciando telemetria OBD2...",
    val hasGpsFix: Boolean = false,
    val gpsSpeedKmh: Double? = null,
    val shiftLightExpiresAtMs: Long? = null,
) {
    enum class Mode { Splash, Simulation, Connecting, Connected, Disconnected }

    fun configuredPid(signal: Signal): Int = pidOverrides[signal] ?: signal.pid

    fun pidLabel(signal: Signal): String =
        "0x" + (if (mode == Mode.Simulation) signal.pid else polledPids[signal] ?: configuredPid(signal)).toPidHex()

    val isActivelyRecording: Boolean
        get() = isRecording && mode == Mode.Connected

    fun isShiftActive(nowMs: Long): Boolean =
        (mode == Mode.Connected || mode == Mode.Simulation) &&
            shiftLightExpiresAtMs?.let { nowMs < it } == true &&
            (values[Signal.RPM] ?: 0.0) >= shiftLightRpm &&
            (values[Signal.Speed] ?: 0.0) > 0.0 &&
            (values[Signal.ActualGear] ?: 0.0) > 0.0

    val injectedCcPerMin: Double?
        get() = values[Signal.FuelRate]
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { it * 1000.0 / 60.0 }

    val barometricAtm: Double?
        get() = values[Signal.Barometric]?.let(::kpaToAtm)

    val barometricAltitude: Int?
        get() = values[Signal.Barometric]?.let(::barometricAltitudeMeters)

    val adapterPeakCeilingHz: Double?
        get() = minLatencyMs?.takeIf { it > 0L }?.let { round((1000.0 / it) * 10.0) / 10.0 }

    val adapterSustainedCeilingHz: Double?
        get() = avgLatencyMs?.takeIf { it > 0.0 }?.let { round((1000.0 / it) * 10.0) / 10.0 }
}

internal class SessionStatistics {
    private var low: Double? = null
    private var high: Double? = null
    private var distanceKm = 0.0
    private var fuelLitres = 0.0
    private var lastPair: Pair<Reading, Reading>? = null
    private var averageStartedAtMs = 0L

    fun resetAdvance() {
        low = null
        high = null
    }

    fun advance(value: Double) {
        low = minOf(low ?: value, value)
        high = maxOf(high ?: value, value)
    }

    fun resetAverage(nowMs: Long) {
        distanceKm = 0.0
        fuelLitres = 0.0
        lastPair = null
        averageStartedAtMs = nowMs
    }

    fun snapshot(base: HudState, readings: Map<Signal, Reading>, nowMs: Long): HudState {
        val fresh = readings.filter { (signal, reading) ->
            nowMs - reading.timeMs <= maxOf(4500L, signal.periodMs * 4)
        }
        val speed = fresh[Signal.Speed]
        val fuel = fresh[Signal.FuelRate]
        val rpm = fresh[Signal.RPM]
        val gear = fresh[Signal.ActualGear]
        val shiftExpiry = if (rpm != null && speed != null && gear != null) {
            minOf(rpm.timeMs, speed.timeMs, gear.timeMs) + SHIFT_INPUT_AGE_MS
        } else null
        val instant = if (speed != null && fuel != null && speed.number > 0 && fuel.number > 0) {
            speed.number / fuel.number
        } else null
        if (speed != null && fuel != null && minOf(speed.timeMs, fuel.timeMs) >= averageStartedAtMs &&
            kotlin.math.abs(speed.timeMs - fuel.timeMs) <= 2500
        ) {
            val previous = lastPair
            if (previous == null || (previous.first.timeMs < speed.timeMs && previous.second.timeMs < fuel.timeMs)) {
                if (previous != null) {
                    val earlierMs = maxOf(previous.first.timeMs, previous.second.timeMs)
                    val elapsedMs = maxOf(speed.timeMs, fuel.timeMs) - earlierMs
                    if (elapsedMs in 1..4000) {
                        distanceKm += (previous.first.number + speed.number) / 2 * elapsedMs / 3_600_000
                        fuelLitres += (previous.second.number + fuel.number) / 2 * elapsedMs / 3_600_000
                    }
                }
                lastPair = speed to fuel
            }
        } else {
            lastPair = null
        }
        return base.copy(
            values = fresh.mapValues { it.value.number },
            advanceMin = low,
            advanceMax = high,
            instant = instant,
            average = if (fuelLitres > 0) distanceKm / fuelLitres else null,
            shiftLightExpiresAtMs = shiftExpiry,
        )
    }
}

internal val SIMULATED_SIGNALS: List<Signal> = listOf(
    Signal.RPM,
    Signal.Speed,
    Signal.ActualGear,
    Signal.FuelRate,
    Signal.Advance,
    Signal.Load,
    Signal.TPS,
    Signal.MAP,
    Signal.LambdaCurrent,
    Signal.LambdaTarget,
    Signal.O2PreCat,
    Signal.O2PostCat,
    Signal.Stft,
    Signal.Trim,
    Signal.Coolant,
    Signal.Intake,
    Signal.AmbientTemp,
    Signal.Barometric,
    Signal.ModuleVoltage,
    Signal.FuelLevel,
    Signal.Ethanol,
)

internal fun simulatedReadings(elapsedMs: Long): Map<Signal, Double> {
    val t = elapsedMs / 1000.0
    return mapOf(
        Signal.RPM to round(3400 + 2550 * sin(t / 5.0)),
        Signal.Speed to round(64 + 32 * sin(t / 6.0)).coerceAtLeast(0.0),
        Signal.ActualGear to 3.0,
        Signal.FuelRate to (5.8 + 2.7 * sin(t / 5.0)),
        Signal.Advance to round((14 + 16 * cos(t / 4.0)) * 2) / 2.0,
        Signal.Load to (52 + 34 * sin(t / 5.0)),
        Signal.TPS to (28 + 24 * sin(t / 5.0)).coerceIn(3.0, 98.0),
        Signal.MAP to round(56 + 32 * sin(t / 5.0)),
        Signal.LambdaCurrent to (0.99 - 0.05 * sin(t / 5.0)),
        Signal.LambdaTarget to 1.0,
        Signal.O2PreCat to (0.47 + 0.34 * sin(t * 1.8)).coerceIn(0.08, 0.90),
        Signal.O2PostCat to (0.65 + 0.05 * sin(t / 7.0)),
        Signal.Stft to round((1.4 + 4.8 * sin(t / 3.5)) * 10) / 10.0,
        Signal.Trim to -3.90625,
        Signal.Coolant to (90 + 3 * sin(t / 15.0)),
        Signal.Intake to (33 + 3 * sin(t / 16.0)),
        Signal.AmbientTemp to (26.0 + 1.0 * sin(t / 20.0)),
        Signal.Barometric to 93.0,
        Signal.ModuleVoltage to (13.96 + 0.16 * sin(t / 9.0)),
        Signal.FuelLevel to 76.0,
        Signal.Ethanol to 72.0,
    )
}
