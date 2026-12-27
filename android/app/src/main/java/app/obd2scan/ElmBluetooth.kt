package app.obd2scan

import android.annotation.SuppressLint
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

internal sealed interface ElmEvent {
    data class Connected(
        val ecu: String,
        val protocol: String,
        val adapterVersion: String?,
        val supportedPidCount: Int,
        val activePidCount: Int,
        val targetRateHz: Double,
    ) : ElmEvent

    data class Sample(
        val signal: Signal,
        val reading: Reading?,
        val latencyMs: Long,
    ) : ElmEvent
}

internal class ElmBluetooth(private val socket: BluetoothSocket) {
    private var previousCommandMs: Long? = null

    @SuppressLint("MissingPermission")
    fun events() = flow<ElmEvent> {
        try {
            coroutineScope {
                val timeout = launch {
                    delay(12_000)
                    close()
                }
                try {
                    socket.connect()
                } finally {
                    timeout.cancel()
                }
            }
            val atzBanner = command("ATZ", 5000)
            for (setup in listOf("ATE0", "ATL1", "ATS1", "ATH1", "ATAT1", "ATSP0")) {
                if ("OK" !in command(setup).split(Regex("\\s+"))) {
                    throw IOException("O adaptador rejeitou a configuração ELM327 ($setup).")
                }
            }
            val atiResponse = runCatching { command("ATI") }.getOrNull().orEmpty()
            val adapterVersion = parseAdapterVersion(atiResponse) ?: parseAdapterVersion(atzBanner)

            val initial = command("0100", 30_000)
            val protocol = command("ATDPN").trim().uppercase(Locale.US).removePrefix("A")
            if (protocol !in "1".."9" || protocol.length != 1) {
                throw IOException("Protocolo OBD2 não identificado. Verifique a ignição.")
            }
            val basic = ElmProtocol.responses(initial, 0, protocol)
            val ecu = basic.keys.firstOrNull { it == "7E8" && 0x0C in ElmProtocol.supported(0, basic.getValue(it)) }
                ?: basic.keys.firstOrNull { 0x0C in ElmProtocol.supported(0, basic.getValue(it)) }
                ?: basic.keys.firstOrNull { basic.getValue(it).size == 4 }
                ?: throw IOException("A ECU não respondeu. Verifique a ignição e o adaptador.")

            val pids = ElmProtocol.supported(0, basic.getValue(ecu)).toMutableSet()
            for (base in listOf(0x20, 0x40, 0x60)) {
                if (base !in pids) break
                val map = request(base, protocol)[ecu] ?: break
                pids += ElmProtocol.supported(base, map)
            }
            val supportedDataPidCount = pids.count { it % 0x20 != 0 }
            val supported = Signal.entries.filter { signal ->
                signal.pid in pids && !(signal == Signal.LambdaVoltage && Signal.LambdaCurrent.pid in pids)
            }
            if (supported.isEmpty()) throw IOException("A ECU não anunciou os dados usados pelo painel.")

            emit(
                ElmEvent.Connected(
                    ecu = ecu,
                    protocol = protocol,
                    adapterVersion = adapterVersion,
                    supportedPidCount = supportedDataPidCount,
                    activePidCount = supported.size,
                    targetRateHz = targetPollingRateHz(supported),
                ),
            )

            val due = supported.associateWith { 0L }.toMutableMap()
            while (true) {
                val signal = supported.minBy { due.getValue(it) }
                val waitingMs = due.getValue(signal) - SystemClock.elapsedRealtime()
                if (waitingMs > 0) delay(waitingMs)
                val reqStartMs = SystemClock.elapsedRealtime()
                val payload = request(signal.pid, protocol)[ecu]
                val now = SystemClock.elapsedRealtime()
                val latencyMs = (now - reqStartMs).coerceAtLeast(1L)
                val number = payload?.let(signal::decode)
                val rawHex = payload?.joinToString("") { "%02X".format(Locale.US, it.toInt() and 255) }
                due[signal] = now + signal.periodMs
                emit(ElmEvent.Sample(signal, number?.let { Reading(it, now, rawHex) }, latencyMs))
            }
        } finally {
            close()
        }
    }.flowOn(Dispatchers.IO)

    private fun parseAdapterVersion(raw: String): String? =
        raw.lineSequence()
            .map { line -> line.filter { it in ' '..'~' }.trim() }
            .firstOrNull { line ->
                line.isNotEmpty() &&
                    !line.equals("ATI", ignoreCase = true) &&
                    !line.equals("ATZ", ignoreCase = true) &&
                    line != "?" &&
                    line != "OK"
            }

    private suspend fun request(pid: Int, protocol: String): Map<String, ByteArray> {
        val response = command("01%02X".format(Locale.US, pid))
        if (listOf("CAN ERROR", "BUS ERROR", "STOPPED", "BUFFER FULL", "UNABLE TO CONNECT")
                .any { it in response.uppercase(Locale.US) }) {
            throw IOException("O adaptador perdeu a comunicação com a ECU.")
        }
        return ElmProtocol.responses(response, pid, protocol)
    }

    private suspend fun command(text: String, timeoutMs: Long = 2200): String {
        previousCommandMs?.let { previous ->
            delay((50 - (SystemClock.elapsedRealtime() - previous)).coerceAtLeast(0))
        }
        val start = SystemClock.elapsedRealtime()
        previousCommandMs = start
        socket.outputStream.write((text + "\r").toByteArray(Charsets.US_ASCII))
        val input = socket.inputStream
        val result = StringBuilder()
        while (SystemClock.elapsedRealtime() - start < timeoutMs) {
            if (input.available() == 0) {
                delay(10)
                continue
            }
            val next = input.read()
            if (next == -1) throw IOException("O adaptador encerrou a conexão.")
            if (next == '>'.code) return result.toString().trim()
            result.append(next.toChar())
            if (result.length > 4096) throw IOException("Resposta do adaptador acima do limite.")
        }
        throw IOException("O adaptador demorou para responder ($text).")
    }

    fun close() {
        runCatching { socket.close() }
    }
}
