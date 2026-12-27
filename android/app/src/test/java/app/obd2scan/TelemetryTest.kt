package app.obd2scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
}
