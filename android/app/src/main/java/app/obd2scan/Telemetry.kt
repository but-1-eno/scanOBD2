package app.obd2scan

import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

internal enum class Signal(val pid: Int, val bytes: Int, val periodMs: Long) {
    RPM(0x0C, 2, 180),
    Speed(0x0D, 1, 500),
    FuelRate(0x5E, 2, 650),
    Advance(0x0E, 1, 400),
    Load(0x04, 1, 550),
    LambdaVoltage(0x24, 4, 550),
    LambdaCurrent(0x34, 4, 550),
    LambdaTarget(0x44, 2, 950),
    Coolant(0x05, 1, 2400),
    Intake(0x0F, 1, 2400),
    Trim(0x07, 1, 2000);

    fun decode(payload: ByteArray): Double? {
        if (payload.size != bytes) return null
        val a = payload[0].toInt() and 255
        val ab = if (bytes > 1) a * 256 + (payload[1].toInt() and 255) else 0
        return when (this) {
            RPM -> ab / 4.0
            Speed -> a.toDouble()
            FuelRate -> ab / 20.0
            Advance -> a / 2.0 - 64
            Load -> a * 100.0 / 255
            LambdaVoltage, LambdaCurrent, LambdaTarget -> ab / 32768.0
            Coolant, Intake -> a - 40.0
            Trim -> (a - 128) * 100.0 / 128
        }
    }
}

internal data class Reading(val number: Double, val timeMs: Long)

internal data class HudState(
    val mode: Mode = Mode.Simulation,
    val message: String? = null,
    val ecu: String? = null,
    val values: Map<Signal, Double> = emptyMap(),
    val advanceMin: Double? = null,
    val advanceMax: Double? = null,
    val instant: Double? = null,
    val average: Double? = null,
) {
    enum class Mode { Simulation, Connecting, Connected, Disconnected }
}

internal class SessionStatistics {
    private var low: Double? = null
    private var high: Double? = null
    private var distanceKm = 0.0
    private var fuelLitres = 0.0
    private var lastPair: Pair<Reading, Reading>? = null
    private var averageStartedAtMs = 0L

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
            nowMs - reading.timeMs <= maxOf(1300, signal.periodMs * 3)
        }
        val speed = fresh[Signal.Speed]
        val fuel = fresh[Signal.FuelRate]
        val instant = if (speed != null && fuel != null && speed.number > 0 && fuel.number > 0) {
            speed.number / fuel.number
        } else null
        if (speed != null && fuel != null && minOf(speed.timeMs, fuel.timeMs) >= averageStartedAtMs &&
            kotlin.math.abs(speed.timeMs - fuel.timeMs) <= 1200
        ) {
            val previous = lastPair
            if (previous == null || (previous.first.timeMs < speed.timeMs && previous.second.timeMs < fuel.timeMs)) {
                if (previous != null) {
                    val earlierMs = maxOf(previous.first.timeMs, previous.second.timeMs)
                    val elapsedMs = maxOf(speed.timeMs, fuel.timeMs) - earlierMs
                    if (elapsedMs in 1..2500) {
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
        )
    }
}

internal fun simulatedReadings(elapsedMs: Long): Map<Signal, Double> {
    val t = elapsedMs / 1000.0
    return mapOf(
        Signal.RPM to round(3550 + 2650 * sin(t / 5)),
        Signal.Speed to round(62 + 21 * sin(t / 6)),
        Signal.FuelRate to (6.0 + 2.5 * sin(t / 5)),
        Signal.Advance to round((13 + 17 * cos(t / 4)) * 2) / 2,
        Signal.Load to (54 + 33 * sin(t / 5)),
        Signal.LambdaCurrent to (0.98 - 0.06 * sin(t / 5)),
        Signal.LambdaTarget to 1.0,
        Signal.Coolant to (92 + 2 * sin(t / 14)),
        Signal.Intake to (31 + 3 * sin(t / 16)),
        Signal.Trim to 3.125,
    )
}
