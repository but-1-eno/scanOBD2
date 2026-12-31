package app.obd2scan

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal class MainActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[HudViewModel::class.java] }
    private var picker by mutableStateOf<AdapterPicker?>(null)
    private var serviceBound = false
    private var confirmExit by mutableStateOf(false)
    private var requestedStartupPermissions = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.onPermissionsUpdated()
        if (granted) listPaired()
        else picker = AdapterPicker("Autorize Dispositivos próximos para se conectar ao adaptador.")
    }

    private val telemetryPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        model.onPermissionsUpdated()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
        AppExit.attach(this)
        if (savedInstanceState == null && !requestedStartupPermissions) {
            requestedStartupPermissions = true
            requestTelemetryPermissionsIfNeeded()
        }
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            ObdTheme(state.backgroundHex, state.strongBorders) {
                Hud(
                    state = state,
                    onConnect = ::chooseAdapter,
                    onExit = { confirmExit = true },
                    onDisconnect = model::disconnect,
                    onSimulate = {
                        requestTelemetryPermissionsIfNeeded()
                        model.simulate()
                    },
                    onResetAverage = model::resetAverage,
                    onToggleRecording = model::toggleRecording,
                    onSelectBackground = model::selectBackground,
                    onSetStrongBorders = model::setStrongBorders,
                    onSetVerticalRpmLayout = model::setVerticalRpmLayout,
                    onAdjustShiftRpm = model::adjustShiftLightRpm,
                    onResetThemeDefaults = model::resetThemeDefaults,
                    onScanPids = model::scanPids,
                    onSetPid = model::setPid,
                )
                if (confirmExit) {
                    AlertDialog(
                        onDismissRequest = { confirmExit = false },
                        title = { Text("Sair do aplicativo") },
                        text = { Text("Deseja sair? A gravação e a conexão OBD2 serão encerradas.") },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmExit = false
                                AppExit.request(this@MainActivity)
                            }) { Text("Sair") }
                        },
                        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Cancelar") } },
                    )
                }
                picker?.let { list ->
                    AlertDialog(
                        onDismissRequest = { picker = null },
                        title = { Text("Bluetooth clássico OBD2") },
                        text = {
                            Column(
                                Modifier
                                    .heightIn(max = 260.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(list.message)
                                for (device in list.devices) {
                                    TextButton(onClick = {
                                        picker = null
                                        requestTelemetryPermissionsIfNeeded()
                                        model.connect(device.device)
                                    }) { Text(device.label) }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                picker = null
                                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                            }) { Text("Ajustes Bluetooth") }
                        },
                        dismissButton = { TextButton(onClick = { picker = null }) { Text("Fechar") } },
                    )
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, TelemetryService::class.java)
        serviceBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        if (serviceBound) {
            runCatching { unbindService(serviceConnection) }
            serviceBound = false
        }
        super.onStop()
    }

    private fun requestTelemetryPermissionsIfNeeded() {
        val needed = buildList {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            telemetryPermissions.launch(needed.toTypedArray())
        }
    }

    private fun chooseAdapter() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listPaired()
        }
    }

    @SuppressLint("MissingPermission")
    private fun listPaired() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            picker = AdapterPicker("Bluetooth indisponível neste aparelho.")
            return
        }
        if (!adapter.isEnabled) {
            picker = AdapterPicker("Ative o Bluetooth e pareie o adaptador OBD2 nos ajustes do Android.")
            return
        }
        val lastAddr = model.state.value.deviceAddress
        val devices = adapter.bondedDevices.filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
            .map { device ->
                val rawName = device.name ?: device.address
                val label = if (device.address == lastAddr) "$rawName · último usado" else rawName
                PairedAdapter(device, label)
            }
            .sortedWith(
                compareByDescending<PairedAdapter> { it.device.address == lastAddr }
                    .thenByDescending { it.label.contains("OBD", true) }
                    .thenBy { it.label },
            )
        val message = if (devices.isEmpty()) {
            "Nenhum adaptador clássico pareado. Pareie o adaptador OBD2 nos ajustes do Android e tente novamente."
        } else {
            "Selecione o adaptador OBD2 entre os dispositivos pareados."
        }
        picker = AdapterPicker(message, devices)
    }
}

private data class AdapterPicker(val message: String, val devices: List<PairedAdapter> = emptyList())
private data class PairedAdapter(val device: BluetoothDevice, val label: String)
