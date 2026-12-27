package app.obd2scan

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal class MainActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[HudViewModel::class.java] }
    private var picker by mutableStateOf<AdapterPicker?>(null)
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listPaired()
        else picker = AdapterPicker("Autorize Dispositivos próximos para se conectar ao adaptador.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            ObdTheme {
                Hud(state, ::chooseAdapter, model::disconnect, model::simulate, model::resetAverage)
                picker?.let { list ->
                    AlertDialog(
                        onDismissRequest = { picker = null },
                        title = { Text("Bluetooth clássico") },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                Text(list.message)
                                for (device in list.devices) {
                                    TextButton(onClick = {
                                        picker = null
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

    private fun chooseAdapter() {
        if (Build.VERSION.SDK_INT >= 31 &&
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
        val devices = adapter.bondedDevices.filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
            .map { device -> PairedAdapter(device, device.name ?: device.address) }
            .sortedWith(compareByDescending<PairedAdapter> { it.label.contains("OBD", true) }.thenBy { it.label })
        val message = if (devices.isEmpty()) {
            "Nenhum adaptador clássico pareado. Pareie o adaptador OBD2 nos ajustes do Android e tente novamente."
        } else {
            "Selecione o OBDII entre os dispositivos pareados."
        }
        picker = AdapterPicker(message, devices)
    }
}

private data class AdapterPicker(val message: String, val devices: List<PairedAdapter> = emptyList())
private data class PairedAdapter(val device: BluetoothDevice, val label: String)
