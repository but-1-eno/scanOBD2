package app.obd2scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryTest {
    @Test
    fun mode01ResponseKeepsEachEcuAndRejectsAnotherPid() {
        val text = "SEARCHING...\r7E8 04 41 0C 1A F8 00 00 00\r7E9 03 41 0D 32\r7EA 04 41 0C 0C 80"
        val rpm = ElmProtocol.responses(text, 0x0C, "6")
        assertEquals(setOf("7E8", "7EA"), rpm.keys)
        assertEquals(1726.0, rpm["7E8"]?.let(Signal.RPM::decode))
        assertEquals(800.0, rpm["7EA"]?.let(Signal.RPM::decode))
    }

    @Test
    fun acceptsExtendedCanAndLegacyTimingAdvance() {
        val can = ElmProtocol.responses("18 DA F1 10 03 41 0E 74", 0x0E, "7")
        val legacy = ElmProtocol.responses("48 6B 10 41 0E 74 00", 0x0E, "3")
        assertEquals(-6.0, can["18DAF110"]?.let(Signal.Advance::decode))
        assertEquals(-6.0, legacy["10"]?.let(Signal.Advance::decode))
        assertNull(Signal.LambdaCurrent.decode(byteArrayOf(0x7F, 0xFF.toByte())))
    }

    @Test
    fun bitmapContainsAdvertisedPidsOnly() {
        val map = ElmProtocol.supported(0, byteArrayOf(0x18, 0x10, 0x00, 0x01))
        assertEquals(setOf(0x04, 0x05, 0x0C, 0x20), map)
        assertFalse(0x0E in map)
    }

    @Test
    fun pidEditorAcceptsMode01AndRejectsDiscoveryPidsAndOtherModes() {
        assertEquals(0x5E, parsePid(" 0x5e "))
        assertEquals(0x5E, parsePid("015E"))
        for (input in listOf("", "-1", " 22F190", "025E", "0100", "20", "01E0", "100")) {
            assertNull(parsePid(input))
        }
    }

    @Test
    fun pollingUsesManualPidEvenWhenEcuDidNotAdvertiseItAndRestoreUsesDefault() {
        val advertised = setOf(Signal.Speed.pid, Signal.LambdaCurrent.pid, Signal.LambdaVoltage.pid)
        val defaults = pollingPids(advertised, emptyMap())
        assertNull(defaults[Signal.FuelRate])
        assertNull(defaults[Signal.LambdaVoltage])
        assertEquals(Signal.LambdaCurrent.pid, defaults[Signal.LambdaCurrent])

        val remapped = pollingPids(advertised, mapOf(Signal.FuelRate to 0x9D, Signal.LambdaVoltage to 0x25))
        assertEquals(0x9D, remapped[Signal.FuelRate])
        assertEquals(0x25, remapped[Signal.LambdaVoltage])
        assertNull(remapped[Signal.LambdaCurrent])
        assertEquals(Signal.Speed.pid, remapped[Signal.Speed])

        val forced = pollingPids(advertised, mapOf(Signal.FuelRate to Signal.FuelRate.pid))
        assertEquals(Signal.FuelRate.pid, forced[Signal.FuelRate])
    }

    @Test
    fun consumptionResetKeepsAdvanceExtremesAndCurrentConsumption() {
        val stats = SessionStatistics()
        stats.advance(18.5)
        stats.advance(-6.0)
        stats.advance(32.0)
        fun at(now: Long) = stats.snapshot(
            HudState(),
            mapOf(Signal.Speed to Reading(60.0, now), Signal.FuelRate to Reading(6.0, now)),
            now,
        )
        assertNull(at(1000).average)
        assertEquals(10.0, at(2000).average ?: 0.0, 0.001)
        stats.resetAverage(2500)
        val reset = at(2500)
        assertNull(reset.average)
        assertEquals(10.0, reset.instant)
        assertEquals(-6.0, reset.advanceMin)
        assertEquals(32.0, reset.advanceMax)
    }

    @Test
    fun disconnectedErrorClearsSessionAveragesAndAdvanceExtremes() {
        val active = HudState(
            mode = HudState.Mode.Connected,
            ecu = "7E8",
            values = mapOf(Signal.RPM to 2450.0, Signal.Advance to 14.0),
            advanceMin = -4.5,
            advanceMax = 29.0,
            instant = 11.4,
            average = 10.8,
            hasGpsFix = true,
            gpsSpeedKmh = 72.0,
        )
        val disconnected = active.asDisconnectedError("O adaptador encerrou a conexão.")
        assertEquals(HudState.Mode.Disconnected, disconnected.mode)
        assertEquals("O adaptador encerrou a conexão.", disconnected.message)
        assertNull(disconnected.ecu)
        assertTrue(disconnected.values.isEmpty())
        assertNull(disconnected.instant)
        assertNull(disconnected.average)
        assertNull(disconnected.advanceMin)
        assertNull(disconnected.advanceMax)
        assertFalse(disconnected.hasGpsFix)
        assertNull(disconnected.gpsSpeedKmh)
    }

    @Test
    fun decodesMode01PidsAndBarometricAtm() {
        assertEquals(40.0, Signal.MAP.decode(byteArrayOf(0x28)) ?: 0.0, 0.001)
        assertEquals(20.0, Signal.TPS.decode(byteArrayOf(0x33)) ?: 0.0, 0.01)
        assertEquals(0.4, Signal.O2PreCat.decode(byteArrayOf(0x50, 0x80.toByte())) ?: 0.0, 0.001)
        assertEquals(1.275, Signal.O2PostCat.decode(byteArrayOf(0xFF.toByte(), 0xFF.toByte())) ?: 0.0, 0.001)
        assertEquals(6.25, Signal.Stft.decode(byteArrayOf(0x88.toByte())) ?: 0.0, 0.001)
        assertEquals(12.0, Signal.ModuleVoltage.decode(byteArrayOf(0x2E, 0xE0.toByte())) ?: 0.0, 0.001)
        assertEquals(60.0, Signal.FuelLevel.decode(byteArrayOf(0x99.toByte())) ?: 0.0, 0.01)
        assertEquals(40.0, Signal.Ethanol.decode(byteArrayOf(0x66)) ?: 0.0, 0.01)
        assertEquals(100.0, Signal.Barometric.decode(byteArrayOf(0x64)) ?: 0.0, 0.001)

        val state = HudState(values = mapOf(Signal.Barometric to 101.325))
        assertEquals(1.0, state.barometricAtm ?: 0.0, 0.0001)
    }

    @Test
    fun injectedFlowConvertsLitresPerHourAndDistinguishesZeroFromUnavailable() {
        assertNull(HudState().injectedCcPerMin)
        assertEquals(100.0, HudState(values = mapOf(Signal.FuelRate to 6.0)).injectedCcPerMin ?: -1.0, 0.001)
        assertEquals(0.0, HudState(values = mapOf(Signal.FuelRate to 0.0)).injectedCcPerMin ?: -1.0, 0.001)
    }

    @Test
    fun decodesAdvertisedActualGearAndKeepsNeutralDistinctFromMissing() {
        val payload = ElmProtocol.responses("7E8 06 41 A4 03 30 04 00", 0xA4, "6").getValue("7E8")
        assertEquals(3.0, Signal.ActualGear.decode(payload))
        assertEquals(0.0, Signal.ActualGear.decode(byteArrayOf(0x01, 0x00, 0x04, 0x00)))
        assertNull(Signal.ActualGear.decode(byteArrayOf(0x02, 0x30, 0x04, 0x00)))
        assertNull(Signal.ActualGear.decode(byteArrayOf(0x01, 0x30)))
    }

    @Test
    fun shiftLightRequiresFreshRpmPositiveObdSpeedAndEngagedGear() {
        val now = 10_000L
        val base = HudState(mode = HudState.Mode.Connected, shiftLightRpm = 5800, gpsSpeedKmh = 60.0)
        val engaged = mapOf(
            Signal.RPM to Reading(5800.0, now),
            Signal.Speed to Reading(60.0, now),
            Signal.ActualGear to Reading(2.0, now),
        )
        fun active(readings: Map<Signal, Reading>): Boolean =
            SessionStatistics().snapshot(base, readings, now).isShiftActive(now)

        assertTrue(active(engaged))
        assertFalse(active(engaged + (Signal.RPM to Reading(5799.0, now))))
        assertFalse(active(engaged + (Signal.Speed to Reading(0.0, now))))
        assertFalse(active(engaged - Signal.Speed))
        assertFalse(active(engaged + (Signal.ActualGear to Reading(0.0, now))))
        assertFalse(active(engaged - Signal.ActualGear))
        assertFalse(active(engaged + (Signal.ActualGear to Reading(2.0, now - 2000))))

        val valid = SessionStatistics().snapshot(base, engaged, now)
        assertFalse(valid.isShiftActive(now + 2000))
        assertFalse(valid.copy(mode = HudState.Mode.Disconnected).isShiftActive(now))
    }

    @Test
    fun wcagPaletteSwitchesAutomaticallyBetweenDarkAndDayThemes() {
        val carbon = paletteForBackground(ThemePreset.Carbon.hex, strongBorders = false)
        assertFalse(carbon.isDayPalette)
        assertTrue(carbon.inkContrastRatio >= 4.5)
        assertTrue(carbon.greenContrastRatio >= 4.5)

        val day = paletteForBackground(ThemePreset.DayMode.hex, strongBorders = true)
        assertTrue(day.isDayPalette)
        assertTrue(day.inkContrastRatio >= 15.0)
        assertTrue(day.greenContrastRatio >= 4.5)
    }

    @Test
    fun throughputTrackerMeasuresRollingRateLatencyAndThrottlesPublish() {
        val tracker = ThroughputTracker(windowMs = 2500L)
        val first = tracker.record(nowMs = 125L, latencyMs = 125L)
        assertEquals(8.0, first?.actualRateHz ?: 0.0, 0.01)
        assertEquals(125.0, first?.avgLatencyMs ?: 0.0, 0.01)
        assertEquals(125L, first?.minLatencyMs)

        // Within 500ms publish throttle window -> returns null to avoid UI recomposition spam
        assertNull(tracker.record(nowMs = 250L, latencyMs = 115L))
        assertNull(tracker.record(nowMs = 375L, latencyMs = 120L))
        assertNull(tracker.record(nowMs = 500L, latencyMs = 130L))

        val second = tracker.record(nowMs = 625L, latencyMs = 125L)
        assertEquals(8.0, second?.actualRateHz ?: 0.0, 0.01)
        assertEquals(123.0, second?.avgLatencyMs ?: 0.0, 0.01)
        assertEquals(115L, second?.minLatencyMs)

        val diagState = HudState(minLatencyMs = 125L, avgLatencyMs = 125.0)
        assertEquals(8.0, diagState.adapterPeakCeilingHz ?: 0.0, 0.01)
        assertEquals(8.0, diagState.adapterSustainedCeilingHz ?: 0.0, 0.01)
    }

    @Test
    fun simulationModeNeverCountsAsActivelyRecording() {
        assertFalse(HudState(mode = HudState.Mode.Simulation, isRecording = true).isActivelyRecording)
        assertFalse(HudState(mode = HudState.Mode.Splash, isRecording = true).isActivelyRecording)
        assertFalse(HudState(mode = HudState.Mode.Connecting, isRecording = true).isActivelyRecording)
        assertFalse(HudState(mode = HudState.Mode.Disconnected, isRecording = true).isActivelyRecording)
        assertFalse(HudState(mode = HudState.Mode.Connected, isRecording = false).isActivelyRecording)
        assertTrue(HudState(mode = HudState.Mode.Connected, isRecording = true).isActivelyRecording)
    }

    @Test
    fun decodesAmbientAirTemperaturePid46() {
        assertEquals(0x46, Signal.AmbientTemp.pid)
        assertEquals(1, Signal.AmbientTemp.bytes)
        assertEquals(4000L, Signal.AmbientTemp.periodMs)
        assertEquals(26.0, Signal.AmbientTemp.decode(byteArrayOf(0x42)) ?: 0.0, 0.001)
        assertEquals(0.0, Signal.AmbientTemp.decode(byteArrayOf(0x28)) ?: 0.0, 0.001)
        assertEquals(-40.0, Signal.AmbientTemp.decode(byteArrayOf(0x00)) ?: 0.0, 0.001)
        assertNull(Signal.AmbientTemp.decode(byteArrayOf(0x42, 0x00)))
    }
}
