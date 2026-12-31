package app.obd2scan

import android.app.Application
import android.bluetooth.BluetoothDevice
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

/**
 * Lightweight UI ViewModel delegating to [TelemetryEngine] / [TelemetryService].
 * When [MainActivity] is minimized or destroyed by Android to save memory, [onCleared]
 * intentionally leaves [TelemetryService] running so background OBD2 + GPS SQLite logging continues.
 */
internal class HudViewModel(application: Application) : AndroidViewModel(application) {
    private val engine = TelemetryEngine.get(application)
    val state: StateFlow<HudState> = engine.state

    fun simulate() = engine.simulate()

    fun connect(device: BluetoothDevice) = engine.connect(device)

    fun disconnect() = engine.disconnect()

    fun onPermissionsUpdated() = engine.onPermissionsUpdated()

    fun resetAverage() = engine.resetAverage()
    fun scanPids() = engine.scanPids()
    fun setPid(signal: Signal, pid: Int?) = engine.setPid(signal, pid)

    fun toggleRecording() = engine.toggleRecording()

    fun selectBackground(hexInput: String): Boolean = engine.selectBackground(hexInput)

    fun setStrongBorders(strong: Boolean) = engine.setStrongBorders(strong)

    fun setVerticalRpmLayout(vertical: Boolean) = engine.setVerticalRpmLayout(vertical)

    fun adjustShiftLightRpm(delta: Int) = engine.adjustShiftLightRpm(delta)

    fun resetThemeDefaults() = engine.resetThemeDefaults()
}

internal fun HudState.asDisconnectedError(message: String): HudState = copy(
    mode = HudState.Mode.Disconnected,
    message = message,
    ecu = null,
    protocol = null,
    adapterVersion = null,
    supportedPidCount = 0,
    activePidCount = 0,
    advertisedPids = emptySet(),
    polledPids = emptyMap(),
    scanningPids = false,
    pidScanFailed = false,
    targetRateHz = 0.0,
    actualRateHz = null,
    avgLatencyMs = null,
    minLatencyMs = null,
    lastLatencyMs = null,
    values = emptyMap(),
    advanceMin = null,
    advanceMax = null,
    instant = null,
    average = null,
    splashFallback = false,
    hasGpsFix = false,
    gpsSpeedKmh = null,
)
