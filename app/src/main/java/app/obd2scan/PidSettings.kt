package app.obd2scan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun PidSettingsActions(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onScanPids: () -> Unit,
    onSetPid: (Signal, Int?) -> Unit,
) {
    var showScan by remember { mutableStateOf(false) }
    var showMappings by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Signal?>(null) }
    val mappingList = rememberLazyListState()

    Row(horizontalArrangement = Arrangement.spacedBy(ui.dp(8f))) {
        ActionChip("VARRER PIDS", palette.ink, palette, ui) {
            showScan = true
            onScanPids()
        }
        ActionChip("PIDS EM USO", palette.ink, palette, ui) { showMappings = true }
    }

    if (showScan) {
        val advertised = remember(state.advertisedPids) { state.advertisedPids.sorted() }
        AlertDialog(
            onDismissRequest = { showScan = false },
            title = { Text("Varredura de PIDs") },
            text = {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    item {
                        Text(when {
                            state.mode != HudState.Mode.Connected -> "Conecte o adaptador OBD2 com a ignição ligada para varrer os PIDs."
                            state.scanningPids -> "Consultando a ECU…"
                            state.pidScanFailed -> "A ECU não respondeu à varredura. Os PIDs da última consulta aparecem abaixo."
                            advertised.isEmpty() -> "A ECU não anunciou PIDs de dados no modo 01."
                            else -> "${advertised.size} PIDs anunciados pela ECU ${state.ecu.orEmpty()} no modo 01."
                        })
                    }
                    if (!state.scanningPids) {
                        items(advertised, key = { it }) { pid ->
                            Text(
                                text = "01${pid.toPidHex()}  ${knownPidLabel(pid)}".trimEnd(),
                                modifier = Modifier.padding(vertical = 5.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showScan = false }) { Text("Fechar") } },
        )
    }

    val signal = editing
    if (showMappings && signal == null) {
        AlertDialog(
            onDismissRequest = { showMappings = false },
            title = { Text("PIDs em uso") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp), state = mappingList) {
                    items(Signal.entries, key = { it.name }) { entry ->
                        val configured = state.configuredPid(entry)
                        val status = when {
                            state.mode != HudState.Mode.Connected -> ""
                            entry !in state.polledPids -> " · Inativo"
                            state.polledPids[entry] != configured -> " · Aplicando"
                            entry in state.values -> " · Com leitura"
                            else -> " · Sem leitura"
                        }
                        Column(
                            Modifier.fillMaxWidth().clickable { editing = entry }.padding(vertical = 5.dp),
                        ) {
                            Text(entry.pidSettingLabel)
                            Text("01${configured.toPidHex()}$status", style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMappings = false }) { Text("Fechar") } },
        )
    }
    if (signal != null) {
        PidEditor(
            signal = signal,
            currentPid = state.configuredPid(signal),
            advertised = state.advertisedPids,
            onDismiss = { editing = null },
            onSave = { pid ->
                onSetPid(signal, pid)
                editing = null
            },
        )
    }
}

@Composable
private fun PidEditor(
    signal: Signal,
    currentPid: Int,
    advertised: Set<Int>,
    onDismiss: () -> Unit,
    onSave: (Int?) -> Unit,
) {
    var draft by remember(signal, currentPid) { mutableStateOf(currentPid.toPidHex()) }
    val pid = parsePid(draft)
    val options = remember(advertised) { advertised.sorted() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(signal.pidSettingLabel) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("PID hexadecimal · Modo 01") },
                        placeholder = { Text(signal.pid.toPidHex()) },
                        isError = draft.isNotBlank() && pid == null,
                        supportingText = if (draft.isNotBlank() && pid == null) {
                            { Text("Informe um PID de dados do modo 01, como 5E ou 015E.") }
                        } else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text("Use um PID com o mesmo formato e unidade do sinal (${signal.bytes} bytes, ${signal.unit}).")
                    Text("Padrão 01${signal.pid.toPidHex()}", style = MaterialTheme.typography.bodySmall)
                }
                if (options.isNotEmpty()) {
                    item { Text("Anunciados pela ECU", style = MaterialTheme.typography.labelLarge) }
                    items(options, key = { it }) { option ->
                        Text(
                            text = "01${option.toPidHex()}  ${knownPidLabel(option)}".trimEnd(),
                            modifier = Modifier.fillMaxWidth().clickable { draft = option.toPidHex() }
                                .padding(vertical = 6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = pid != null, onClick = { pid?.let(onSave) }) { Text("Salvar") }
        },
        dismissButton = {
            TextButton(onClick = { onSave(null) }) { Text("Restaurar padrão") }
        },
    )
}

private fun knownPidLabel(pid: Int): String =
    Signal.entries.firstOrNull { it.pid == pid }?.pidSettingLabel.orEmpty()

private val Signal.pidSettingLabel: String
    get() = when (this) {
        Signal.RPM -> "Rotação"
        Signal.Speed -> "Velocidade OBD"
        Signal.ActualGear -> "Marcha"
        Signal.FuelRate -> "Vazão de combustível · injeção e consumo"
        Signal.Advance -> "Avanço da ignição"
        Signal.Load -> "Carga do motor"
        Signal.LambdaVoltage -> "Lambda B1S1 · banda larga por tensão"
        Signal.LambdaCurrent -> "Lambda B1S1 · banda larga por corrente"
        Signal.LambdaTarget -> "Lambda alvo"
        Signal.Coolant -> "Temperatura do arrefecimento"
        Signal.Intake -> "Temperatura de admissão"
        Signal.AmbientTemp -> "Temperatura ambiente"
        Signal.Trim -> "Ajuste de combustível · LTFT"
        Signal.Stft -> "Ajuste de combustível · STFT"
        Signal.MAP -> "Pressão do coletor · MAP"
        Signal.TPS -> "Posição da borboleta · TPS"
        Signal.O2PreCat -> "Sonda pré-catalisador · B1S1"
        Signal.O2PostCat -> "Sonda pós-catalisador · B1S2"
        Signal.FuelLevel -> "Nível de combustível"
        Signal.Barometric -> "Pressão barométrica"
        Signal.ModuleVoltage -> "Tensão do módulo"
        Signal.Ethanol -> "Teor de etanol"
    }
