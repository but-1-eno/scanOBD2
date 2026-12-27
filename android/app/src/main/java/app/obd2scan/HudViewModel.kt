package app.obd2scan

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

internal class HudViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(HudState())
    val state = mutableState.asStateFlow()
    private var worker: Job? = null
    private var bluetooth: ElmBluetooth? = null
    private var statistics = SessionStatistics()
    private val readings = mutableMapOf<Signal, Reading>()

    init {
        simulate()
    }

    fun simulate() {
        stopWorker()
        resetSession(HudState.Mode.Simulation)
        worker = viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            while (true) {
                val now = SystemClock.elapsedRealtime()
                for ((signal, number) in simulatedReadings(now - started)) {
                    store(signal, Reading(number, now))
                }
                publish(now)
                delay(250)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        stopWorker()
        resetSession(HudState.Mode.Connecting)
        val session = try {
            ElmBluetooth(device.createRfcommSocketToServiceRecord(SPP_UUID))
        } catch (_: SecurityException) {
            showError("Permita o acesso ao Bluetooth e tente novamente.")
            return
        } catch (_: java.io.IOException) {
            showError("Não foi possível abrir o Bluetooth clássico para o adaptador.")
            return
        }
        bluetooth = session
        worker = viewModelScope.launch {
            session.events().catch { error ->
                showError(error.message ?: "Não foi possível conectar por Bluetooth.")
            }.collect { event ->
                when (event) {
                    is ElmEvent.Connected -> {
                        mutableState.value = HudState(HudState.Mode.Connected, ecu = event.ecu)
                    }
                    is ElmEvent.Sample -> {
                        store(event.signal, event.reading)
                        publish(SystemClock.elapsedRealtime())
                    }
                }
            }
        }
    }

    fun disconnect() {
        stopWorker()
        resetSession(HudState.Mode.Disconnected)
    }

    fun resetAverage() {
        statistics.resetAverage(SystemClock.elapsedRealtime())
        mutableState.value = mutableState.value.copy(average = null)
    }

    private fun showError(message: String) {
        readings.clear()
        mutableState.value = mutableState.value.copy(
            mode = HudState.Mode.Disconnected,
            message = message,
            ecu = null,
            values = emptyMap(),
            instant = null,
        )
    }

    private fun resetSession(mode: HudState.Mode) {
        statistics = SessionStatistics()
        readings.clear()
        mutableState.value = HudState(mode)
    }

    private fun store(signal: Signal, reading: Reading?) {
        if (reading == null) {
            readings.remove(signal)
            return
        }
        readings[signal] = reading
        if (signal == Signal.Advance) statistics.advance(reading.number)
    }

    private fun publish(now: Long) {
        mutableState.value = statistics.snapshot(mutableState.value, readings, now)
    }

    private fun stopWorker() {
        worker?.cancel()
        worker = null
        bluetooth?.let { oldSession ->
            viewModelScope.launch(Dispatchers.IO) { oldSession.close() }
        }
        bluetooth = null
    }

    override fun onCleared() {
        bluetooth?.close()
        super.onCleared()
    }

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
