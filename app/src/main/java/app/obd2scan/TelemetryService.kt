package app.obd2scan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Process-scoped telemetry engine shared between [TelemetryService] and UI ([HudViewModel]).
 * Keeps OBD2 Bluetooth SPP polling, native [LocationManager] GPS tracking, and [TelemetryRecorder]
 * SQLite WAL batch logging running uninterrupted when [MainActivity] is minimized or destroyed.
 */
internal class TelemetryEngine private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences = AppPreferences(appContext)
    private val recorder = TelemetryRecorder(appContext) { hasError ->
        mutableState.update { current ->
            if (current.recordingError == hasError) current else current.copy(recordingError = hasError)
        }
    }

    private val mutableState = MutableStateFlow(
        HudState(
            mode = HudState.Mode.Splash,
            deviceName = preferences.lastDeviceName,
            deviceAddress = preferences.lastDeviceAddress,
            isRecording = preferences.isRecording,
            shiftLightRpm = preferences.shiftLightRpm,
            backgroundHex = preferences.backgroundHex,
            strongBorders = preferences.strongBorders,
            verticalRpmLayout = preferences.verticalRpmLayout,
            pidOverrides = preferences.loadPidOverrides(),
            splashProgress = 0f,
            splashFallback = false,
            splashStatus = "Iniciando telemetria OBD2...",
        ),
    )
    val state: StateFlow<HudState> = mutableState.asStateFlow()

    private var worker: Job? = null
    private var bluetooth: ElmBluetooth? = null
    private var statistics = SessionStatistics()
    private val throughput = ThroughputTracker()
    private val readings = mutableMapOf<Signal, Reading>()
    private var activeSessionId: String? = null
    private var gpsListening = false
    private var lastGpsFixRealtimeMs = 0L
    private var lastGpsFromFineProvider = false

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val nowRealtime = SystemClock.elapsedRealtime()
            val isGps = location.provider == LocationManager.GPS_PROVIDER
            if (!isGps && lastGpsFromFineProvider && nowRealtime - lastGpsFixRealtimeMs < 4000L) {
                return
            }
            lastGpsFromFineProvider = isGps
            lastGpsFixRealtimeMs = nowRealtime
            handleLocationFix(location)
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit
    }

    init {
        startSplashAutoConnect()
    }

    fun isSessionRunning(): Boolean {
        val mode = mutableState.value.mode
        return mode == HudState.Mode.Connected ||
            mode == HudState.Mode.Connecting ||
            mode == HudState.Mode.Simulation
    }

    @SuppressLint("MissingPermission")
    fun startSplashAutoConnect() {
        stopWorker()
        val savedAddress = preferences.lastDeviceAddress
        val savedName = preferences.lastDeviceName
        val hasBtPerm = hasBluetoothPermission(appContext)
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
        val remoteDevice = if (savedAddress != null && hasBtPerm && adapter?.isEnabled == true) {
            runCatching { adapter.getRemoteDevice(savedAddress) }
                .getOrNull()
                ?.takeIf { device -> adapter.bondedDevices?.any { it.address == device.address } != false }
        } else {
            null
        }

        val initialStatus = when {
            savedAddress == null -> "Preparando cluster OBD2..."
            !hasBtPerm -> "Aguardando permissão Bluetooth..."
            adapter?.isEnabled != true -> "Bluetooth desativado no aparelho"
            else -> "Conectando a ${savedName ?: savedAddress}..."
        }
        mutableState.update {
            it.copy(
                mode = HudState.Mode.Splash,
                splashProgress = 0f,
                splashFallback = false,
                splashStatus = initialStatus,
                message = null,
            )
        }

        worker = scope.launch {
            val splashStarted = SystemClock.elapsedRealtime()
            val progressJob = launch {
                while (true) {
                    val elapsed = SystemClock.elapsedRealtime() - splashStarted
                    val progress = (elapsed / SPLASH_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                    mutableState.update { current ->
                        if (current.mode != HudState.Mode.Splash) current
                        else current.copy(splashProgress = progress)
                    }
                    if (elapsed >= SPLASH_DURATION_MS) break
                    delay(40)
                }
                if (remoteDevice != null) {
                    mutableState.update { current ->
                        if (current.mode == HudState.Mode.Splash && !current.splashFallback) {
                            current.copy(
                                splashProgress = 1f,
                                splashFallback = true,
                                splashStatus = "Sincronizando ${savedName ?: savedAddress}...",
                            )
                        } else {
                            current
                        }
                    }
                }
            }

            if (remoteDevice == null) {
                progressJob.join()
                val fallbackReason = when {
                    savedAddress == null -> "Selecione o adaptador OBD2 ou simule"
                    !hasBtPerm -> "Autorize Bluetooth para reconectar a ${savedName ?: savedAddress}"
                    else -> "Ative o Bluetooth para reconectar a ${savedName ?: savedAddress}"
                }
                mutableState.update {
                    it.copy(
                        splashProgress = 1f,
                        splashFallback = true,
                        splashStatus = fallbackReason,
                    )
                }
                return@launch
            }

            val session = try {
                ElmBluetooth(remoteDevice.createRfcommSocketToServiceRecord(SPP_UUID))
            } catch (_: SecurityException) {
                progressJob.join()
                mutableState.update {
                    it.copy(
                        splashProgress = 1f,
                        splashFallback = true,
                        splashStatus = "Permita o acesso ao Bluetooth para conectar.",
                    )
                }
                return@launch
            } catch (_: IOException) {
                progressJob.join()
                mutableState.update {
                    it.copy(
                        splashProgress = 1f,
                        splashFallback = true,
                        splashStatus = "Não foi possível abrir o canal Bluetooth.",
                    )
                }
                return@launch
            }

            bluetooth = session
            var connectedOnce = false
            session.events { state.value.pidOverrides }.catch { error ->
                if (!connectedOnce) {
                    progressJob.join()
                    bluetooth = null
                    mutableState.update {
                        it.copy(
                            mode = HudState.Mode.Splash,
                            splashProgress = 1f,
                            splashFallback = true,
                            splashStatus = "${savedName ?: "Adaptador"} fora de alcance.",
                        )
                    }
                } else {
                    showError(error.message ?: "Conexão Bluetooth encerrada.")
                }
            }.collect { event ->
                when (event) {
                    is ElmEvent.Connected -> {
                        connectedOnce = true
                        val remaining = SPLASH_DURATION_MS - (SystemClock.elapsedRealtime() - splashStarted)
                        if (remaining > 0) delay(remaining)
                        progressJob.cancel()
                        val resolvedName = runCatching { remoteDevice.name }.getOrNull() ?: savedName
                        preferences.saveLastDevice(resolvedName, remoteDevice.address)
                        onBluetoothConnected(resolvedName, remoteDevice.address, event)
                    }
                    is ElmEvent.PidPlan -> onPidPlan(event)
                    is ElmEvent.Sample -> onPidSample(event)
                }
            }
        }
    }

    fun simulate() {
        stopWorker()
        resetSession(HudState.Mode.Simulation)
        mutableState.update {
            it.copy(
                ecu = "7E8",
                protocol = "6",
                adapterVersion = "Simulador virtual (sem ELM327)",
                supportedPidCount = 37,
                activePidCount = SIMULATED_SIGNALS.size,
                targetRateHz = targetPollingRateHz(SIMULATED_SIGNALS),
            )
        }
        startGpsIfPermitted()
        // Simulation mode never opens or writes to SQLite recording sessions.
        closeRecordingSession()
        TelemetryService.syncWithEngine(appContext)
        worker = scope.launch {
            val started = SystemClock.elapsedRealtime()
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val nowWallMs = System.currentTimeMillis()
                for ((signal, number) in simulatedReadings(now - started)) {
                    storeAndRecord(signal, Reading(number, now), nowWallMs)
                }
                publish(now)
                delay(250)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        stopWorker()
        val deviceName = runCatching { device.name }.getOrNull() ?: device.address
        val deviceAddress = device.address
        resetSession(
            mode = HudState.Mode.Connecting,
            deviceName = deviceName,
            deviceAddress = deviceAddress,
        )
        startGpsIfPermitted()
        TelemetryService.syncWithEngine(appContext)
        val session = try {
            ElmBluetooth(device.createRfcommSocketToServiceRecord(SPP_UUID))
        } catch (_: SecurityException) {
            showError("Permita o acesso ao Bluetooth e tente novamente.")
            return
        } catch (_: IOException) {
            showError("Não foi possível abrir o Bluetooth clássico para o adaptador.")
            return
        }
        bluetooth = session
        worker = scope.launch {
            session.events { state.value.pidOverrides }.catch { error ->
                showError(error.message ?: "Não foi possível conectar por Bluetooth.")
            }.collect { event ->
                when (event) {
                    is ElmEvent.Connected -> {
                        preferences.saveLastDevice(deviceName, deviceAddress)
                        onBluetoothConnected(deviceName, deviceAddress, event)
                    }
                    is ElmEvent.PidPlan -> onPidPlan(event)
                    is ElmEvent.Sample -> onPidSample(event)
                }
            }
        }
    }

    private fun onBluetoothConnected(
        deviceName: String?,
        deviceAddress: String,
        connected: ElmEvent.Connected,
    ) {
        closeRecordingSession()
        statistics = SessionStatistics()
        throughput.reset()
        readings.clear()
        startGpsIfPermitted()
        mutableState.update {
            it.copy(
                mode = HudState.Mode.Connected,
                message = null,
                ecu = connected.ecu,
                protocol = connected.protocol,
                deviceName = deviceName,
                deviceAddress = deviceAddress,
                adapterVersion = connected.adapterVersion,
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
                splashProgress = 1f,
            )
        }
        if (mutableState.value.isRecording) {
            openRecordingSession(
                deviceName = deviceName,
                deviceAddress = deviceAddress,
                ecu = connected.ecu,
                protocol = connected.protocol,
                simulated = false,
            )
        }
        TelemetryService.syncWithEngine(appContext)
    }

    fun scanPids() {
        val session = bluetooth ?: return
        val current = state.value
        if (current.mode != HudState.Mode.Connected || current.scanningPids) return
        mutableState.update { it.copy(scanningPids = true, pidScanFailed = false) }
        session.scanPids()
    }

    fun setPid(signal: Signal, pid: Int?) {
        if (pid != null && !isDataPid(pid)) return
        preferences.savePid(signal, pid)
        mutableState.update {
            val overrides = if (pid == null) it.pidOverrides - signal else it.pidOverrides + (signal to pid)
            it.copy(pidOverrides = overrides)
        }
    }

    private fun onPidPlan(event: ElmEvent.PidPlan) {
        val current = state.value
        val changed = (current.polledPids.keys + event.polling.keys).filter { signal ->
            current.polledPids[signal] != event.polling[signal]
        }
        val now = SystemClock.elapsedRealtime()
        changed.forEach { readings.remove(it) }
        if (Signal.Advance in changed) statistics.resetAdvance()
        if (Signal.Speed in changed || Signal.FuelRate in changed) statistics.resetAverage(now)
        mutableState.update {
            statistics.snapshot(it, readings, now).copy(
                advertisedPids = event.advertised,
                polledPids = event.polling,
                supportedPidCount = event.advertised.size,
                activePidCount = event.polling.size,
                targetRateHz = targetPollingRateHz(event.polling.keys),
                scanningPids = it.scanningPids && !event.scanFinished,
                pidScanFailed = if (event.scanFinished) event.scanFailed else it.pidScanFailed,
            )
        }
    }

    private fun onPidSample(event: ElmEvent.Sample) {
        val now = SystemClock.elapsedRealtime()
        val perf = throughput.record(now, event.latencyMs)
        storeAndRecord(event.signal, event.reading)
        publish(now, perf)
    }

    fun disconnect() {
        stopWorker()
        stopGpsUpdates()
        resetSession(HudState.Mode.Disconnected)
        TelemetryService.stopService(appContext)
    }

    private var shuttingDown = false

    /**
     * Full teardown: stops worker/Bluetooth/GPS, ends the SQLite session, drains the recorder
     * (flush + WAL checkpoint + close), and drops the singleton so no state survives. [onComplete]
     * runs on the main thread once everything is released.
     */
    fun shutdown(onComplete: () -> Unit) {
        if (shuttingDown) return
        shuttingDown = true
        runCatching { worker?.cancel() }
        worker = null
        closeRecordingSession()
        stopGpsUpdates()
        val session = bluetooth
        bluetooth = null
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { session?.close() }
            runCatching { recorder.closeAndJoin(3000L) }
            withContext(Dispatchers.Main) {
                synchronized(TelemetryEngine) { instance = null }
                runCatching { scope.coroutineContext[Job]?.cancel() }
                onComplete()
            }
        }
    }

    fun onPermissionsUpdated() {
        if (isSessionRunning()) {
            startGpsIfPermitted()
            TelemetryService.syncWithEngine(appContext)
        }
    }

    fun resetAverage() {
        statistics.resetAverage(SystemClock.elapsedRealtime())
        mutableState.update { it.copy(average = null) }
    }

    fun toggleRecording() {
        if (mutableState.value.mode == HudState.Mode.Simulation) {
            closeRecordingSession()
            return
        }
        val next = !mutableState.value.isRecording
        preferences.isRecording = next
        mutableState.update { it.copy(isRecording = next, recordingError = if (!next) false else it.recordingError) }
        if (!next) {
            closeRecordingSession()
        } else {
            val current = mutableState.value
            if (current.mode == HudState.Mode.Connected) {
                openRecordingSession(
                    deviceName = current.deviceName,
                    deviceAddress = current.deviceAddress,
                    ecu = current.ecu,
                    protocol = current.protocol,
                    simulated = false,
                )
            } else {
                closeRecordingSession()
            }
        }
        if (isSessionRunning()) {
            TelemetryService.syncWithEngine(appContext)
        }
    }

    fun selectBackground(hexInput: String): Boolean {
        val normalized = normalizeHexColor(hexInput) ?: return false
        preferences.backgroundHex = normalized
        mutableState.update { it.copy(backgroundHex = normalized) }
        return true
    }

    fun setStrongBorders(strong: Boolean) {
        preferences.strongBorders = strong
        mutableState.update { it.copy(strongBorders = strong) }
    }

    fun setVerticalRpmLayout(vertical: Boolean) {
        preferences.verticalRpmLayout = vertical
        mutableState.update { it.copy(verticalRpmLayout = vertical) }
    }

    fun adjustShiftLightRpm(delta: Int) {
        val next = (mutableState.value.shiftLightRpm + delta)
            .coerceIn(AppPreferences.MIN_SHIFT_RPM, AppPreferences.MAX_SHIFT_RPM)
        preferences.shiftLightRpm = next
        mutableState.update { it.copy(shiftLightRpm = next) }
    }

    fun resetThemeDefaults() {
        preferences.resetVisualDefaults()
        mutableState.update {
            it.copy(
                backgroundHex = ThemePreset.Carbon.hex,
                strongBorders = false,
                shiftLightRpm = DEFAULT_SHIFT_LIGHT_RPM,
                verticalRpmLayout = false,
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun startGpsIfPermitted() {
        if (!hasLocationPermission(appContext)) return
        mainHandler.post {
            if (gpsListening) return@post
            val lm = appContext.getSystemService(LocationManager::class.java) ?: return@post
            val fineGranted = appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            var registered = false
            val providers = runCatching { lm.allProviders }.getOrDefault(emptyList())
            if (fineGranted && LocationManager.GPS_PROVIDER in providers) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        1000L,
                        0f,
                        locationListener,
                        Looper.getMainLooper(),
                    )
                    registered = true
                }
            }
            if (LocationManager.NETWORK_PROVIDER in providers) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        2000L,
                        0f,
                        locationListener,
                        Looper.getMainLooper(),
                    )
                    registered = true
                }
            }
            gpsListening = registered
            val seed = (if (fineGranted) runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull() else null)
                ?: runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
            if (seed != null && System.currentTimeMillis() - seed.time in 0..60_000L) {
                handleLocationFix(seed)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopGpsUpdates() {
        mainHandler.post {
            if (!gpsListening) return@post
            val lm = appContext.getSystemService(LocationManager::class.java)
            runCatching { lm?.removeUpdates(locationListener) }
            gpsListening = false
            lastGpsFromFineProvider = false
        }
    }

    private fun handleLocationFix(location: Location) {
        val nowWallMs = System.currentTimeMillis()
        val speedMps = if (location.hasSpeed()) location.speed.toDouble() else null
        val gpsData = GpsSampleData(
            timestampMs = nowWallMs,
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeM = if (location.hasAltitude()) location.altitude else null,
            speedMps = speedMps,
            bearingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
        )
        mutableState.update {
            it.copy(
                hasGpsFix = true,
                gpsSpeedKmh = speedMps?.let { s -> s * 3.6 },
            )
        }
        val sessionId = activeSessionId
        if (sessionId != null && mutableState.value.isActivelyRecording) {
            recorder.recordGps(sessionId, gpsData)
        }
    }

    private fun showError(message: String) {
        closeRecordingSession()
        stopGpsUpdates()
        statistics = SessionStatistics()
        throughput.reset()
        readings.clear()
        bluetooth = null
        mutableState.update { it.asDisconnectedError(message) }
        TelemetryService.stopService(appContext)
    }

    private fun resetSession(
        mode: HudState.Mode,
        deviceName: String? = preferences.lastDeviceName,
        deviceAddress: String? = preferences.lastDeviceAddress,
    ) {
        closeRecordingSession()
        statistics = SessionStatistics()
        throughput.reset()
        readings.clear()
        mutableState.update {
            it.copy(
                mode = mode,
                message = null,
                ecu = null,
                protocol = null,
                deviceName = deviceName,
                deviceAddress = deviceAddress,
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
                hasGpsFix = if (mode == HudState.Mode.Disconnected) false else it.hasGpsFix,
                gpsSpeedKmh = if (mode == HudState.Mode.Disconnected) null else it.gpsSpeedKmh,
            )
        }
    }

    private fun openRecordingSession(
        deviceName: String?,
        deviceAddress: String?,
        ecu: String?,
        protocol: String?,
        simulated: Boolean,
    ) {
        closeRecordingSession()
        if (simulated || mutableState.value.mode != HudState.Mode.Connected) return
        val sessionId = UUID.randomUUID().toString()
        activeSessionId = sessionId
        recorder.startSession(
            id = sessionId,
            deviceName = deviceName,
            deviceAddress = deviceAddress,
            ecuId = ecu,
            protocol = protocol,
            simulated = false,
        )
    }

    private fun closeRecordingSession() {
        activeSessionId?.let { oldId ->
            recorder.endSession(oldId)
            recorder.flush()
        }
        activeSessionId = null
    }

    private fun storeAndRecord(
        signal: Signal,
        reading: Reading?,
        wallTimestampMs: Long = System.currentTimeMillis(),
    ) {
        if (reading == null) {
            readings.remove(signal)
            return
        }
        readings[signal] = reading
        if (signal == Signal.Advance) statistics.advance(reading.number)
        val sessionId = activeSessionId
        if (sessionId != null && mutableState.value.isActivelyRecording) {
            recorder.recordSample(
                sessionId = sessionId,
                signal = signal,
                value = reading.number,
                rawHex = reading.rawHex,
                pid = reading.pid ?: signal.pid,
                timestampMs = wallTimestampMs,
            )
        }
    }

    private fun publish(now: Long, perf: ThroughputSnapshot? = null) {
        mutableState.update { current ->
            val gpsFresh = current.hasGpsFix && (now - lastGpsFixRealtimeMs <= 12_000L)
            val snap = statistics.snapshot(current, readings, now)
            snap.copy(
                hasGpsFix = gpsFresh,
                gpsSpeedKmh = if (gpsFresh) current.gpsSpeedKmh else null,
                actualRateHz = perf?.actualRateHz ?: current.actualRateHz,
                avgLatencyMs = perf?.avgLatencyMs ?: current.avgLatencyMs,
                minLatencyMs = perf?.minLatencyMs ?: current.minLatencyMs,
                lastLatencyMs = perf?.lastLatencyMs ?: current.lastLatencyMs,
            )
        }
    }

    private fun stopWorker() {
        worker?.cancel()
        worker = null
        closeRecordingSession()
        bluetooth?.let { oldSession ->
            scope.launch(Dispatchers.IO) { oldSession.close() }
        }
        bluetooth = null
    }

    companion object {
        private const val SPLASH_DURATION_MS = 3000L
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: TelemetryEngine? = null

        fun peek(): TelemetryEngine? = instance

        fun get(context: Context): TelemetryEngine =
            instance ?: synchronized(this) {
                instance ?: TelemetryEngine(context.applicationContext).also { instance = it }
            }

        fun hasBluetoothPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        fun hasLocationPermission(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}

internal class TelemetryService : Service() {
    inner class LocalBinder : Binder() {
        val engine: TelemetryEngine
            get() = TelemetryEngine.get(this@TelemetryService)
    }

    private val binder = LocalBinder()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = TelemetryEngine.get(this)
        if (intent?.action == ACTION_STOP) {
            stopForegroundCompat()
            AppExit.request(this)
            return START_NOT_STICKY
        }

        if (!engine.isSessionRunning()) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        engine.startGpsIfPermitted()
        promoteToForeground(engine.state.value)
        return START_STICKY
    }

    override fun onDestroy() {
        stopForegroundCompat()
        super.onDestroy()
    }

    private fun promoteToForeground(state: HudState) {
        val notification = buildNotification(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var types = 0
            if (TelemetryEngine.hasBluetoothPermission(this)) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            if (TelemetryEngine.hasLocationPermission(this)) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (types != 0) {
                runCatching { startForeground(NOTIFICATION_ID, notification, types) }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            runCatching { startForeground(NOTIFICATION_ID, notification, types) }
        } else {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { stopForeground(true) }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Telemetria OBD2 em segundo plano",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Mantém a coleta OBD2 e GPS ativa com o app minimizado"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(state: HudState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, TelemetryService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            state.isActivelyRecording -> "OBD2 Scan · Gravando telemetria"
            state.mode == HudState.Mode.Simulation -> "OBD2 Scan · Simulação ativa (sem gravação)"
            else -> "OBD2 Scan · Telemetria ativa (REC pausado)"
        }
        val sourceText = when (state.mode) {
            HudState.Mode.Connected -> "ECU ${state.ecu ?: "7E8"} · ${state.deviceName ?: "Bluetooth"}"
            HudState.Mode.Connecting -> "Conectando a ${state.deviceName ?: "OBD2"}..."
            HudState.Mode.Simulation -> "Modo simulação"
            else -> "Aguardando sessão"
        }
        val gpsText = if (TelemetryEngine.hasLocationPermission(this)) " · GPS 1 Hz" else ""
        val subtitle = sourceText + gpsText

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause),
            "Parar",
            stopIntent,
        ).build()

        return builder
            .setSmallIcon(R.drawable.ic_vw_logo)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(stopAction)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "obd2_telemetry_recording"
        private const val NOTIFICATION_ID = 7801
        const val ACTION_STOP = "app.obd2scan.action.STOP_TELEMETRY"

        private fun canPromoteToForeground(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                TelemetryEngine.hasBluetoothPermission(context) ||
                TelemetryEngine.hasLocationPermission(context)

        fun syncWithEngine(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, TelemetryService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canPromoteToForeground(app)) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            }
        }

        fun stopService(context: Context) {
            val app = context.applicationContext
            runCatching { app.stopService(Intent(app, TelemetryService::class.java)) }
        }
    }
}
