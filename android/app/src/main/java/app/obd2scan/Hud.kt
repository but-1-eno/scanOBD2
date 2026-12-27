@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.obd2scan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

private val Background = Color(0xFF101617)
private val CardColor = Color(0xFF192224)
private val Track = Color(0xFF344744)
private val Ink = Color(0xFFF0F6F4)
private val Muted = Color(0xFFADBEBA)
private val Mint = Color(0xFFA3F9CF)
private val Amber = Color(0xFFF6CD85)
private val Red = Color(0xFFFF514D)
private val WarmRed = Color(0xFFF39583)
private const val AlertRpm = 5750
private const val GaugeMaxRpm = 7000
private val Portuguese = Locale.forLanguageTag("pt-BR")

@Composable
internal fun ObdTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Mint, background = Background, surface = CardColor, onSurface = Ink,
        ),
        content = content,
    )
}

@Composable
internal fun Hud(
    state: HudState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onSimulate: () -> Unit,
    onResetAverage: () -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Background).windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val fontScale = LocalDensity.current.fontScale
        val sideBySide = maxWidth >= (580 * fontScale).dp
        val thin = maxHeight < 420.dp
        val columns = when {
            maxWidth >= (760 * fontScale).dp -> 4
            maxWidth >= (535 * fontScale).dp -> 3
            maxWidth >= (310 * fontScale).dp -> 2
            else -> 1
        }
        val gap = if (thin) 8.dp else 10.dp
        val padding = if (thin) 10.dp else 16.dp
        val cardWidth = (maxWidth - padding * 2 - gap * (columns - 1)) / columns
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            HudHeader(state, onConnect, onDisconnect, onSimulate)
            state.message?.let { Text(it, color = Amber, fontSize = 14.sp) }
            if (sideBySide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Tachometer(state, thin, Modifier.weight(1.3f))
                    Consumption(state, thin, onResetAverage, Modifier.weight(1f))
                }
            } else {
                Tachometer(state, thin, Modifier.fillMaxWidth())
                Consumption(state, thin, onResetAverage, Modifier.fillMaxWidth())
            }
            val values = state.values
            val metricBig = if (thin) 42 else 48
            val metricSmall = if (thin) 29 else 34
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(gap),
                maxItemsInEachRow = columns,
            ) {
                val card = Modifier.width(cardWidth)
                Load(values[Signal.Load], metricBig, card)
                Metric(
                    "Lambda medida", values[Signal.LambdaCurrent] ?: values[Signal.LambdaVoltage],
                    "", metricBig, card, decimals = 2, emphasis = true,
                )
                Metric("Arrefecimento", values[Signal.Coolant], "°C", metricBig, card, decimals = 0)
                Metric("Avanço de ignição", values[Signal.Advance], "°", metricSmall, card, signed = true) {
                    val min = state.advanceMin?.let { format(it, signed = true) + "°" } ?: "—"
                    val max = state.advanceMax?.let { format(it, signed = true) + "°" } ?: "—"
                    Text("Mín. $min  Máx. $max", fontSize = 12.sp, color = Muted)
                }
                Metric("Lambda alvo", values[Signal.LambdaTarget], "", metricSmall, card, decimals = 2)
                Metric("Ar de admissão", values[Signal.Intake], "°C", metricSmall, card, decimals = 0)
                Metric("Correção de longo prazo", values[Signal.Trim], "%", metricSmall, card, signed = true) {
                    Text("Combustível · LTFT B1", color = Muted, fontSize = 11.sp)
                }
                Metric("Vazão do motor", values[Signal.FuelRate]?.let { it * 1000 / 60 }, "cc/min", metricSmall, card, decimals = 0)
            }
        }
    }
}

@Composable
private fun HudHeader(state: HudState, connect: () -> Unit, disconnect: () -> Unit, simulate: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.align(Alignment.CenterVertically)) {
            Text("OBD2 SCAN", color = Ink, fontWeight = FontWeight.Black, fontSize = 23.sp)
            val label = when (state.mode) {
                HudState.Mode.Simulation -> "Dados simulados"
                HudState.Mode.Connecting -> "Conectando por Bluetooth"
                HudState.Mode.Connected -> "Bluetooth conectado · ECU ${state.ecu.orEmpty()}"
                HudState.Mode.Disconnected -> "Adaptador desconectado"
            }
            Text(label, color = if (state.mode == HudState.Mode.Connected) Mint else Muted, fontSize = 12.sp)
        }
        when (state.mode) {
            HudState.Mode.Connecting, HudState.Mode.Connected ->
                OutlinedButton(onClick = disconnect) { Text("Desconectar") }
            HudState.Mode.Simulation, HudState.Mode.Disconnected ->
                OutlinedButton(onClick = connect) { Text("Conectar Bluetooth") }
        }
        if (state.mode == HudState.Mode.Disconnected) {
            TextButton(onClick = simulate) { Text("Simular") }
        }
    }
}

@Composable
private fun Tachometer(state: HudState, compact: Boolean, modifier: Modifier) {
    val rpm = state.values[Signal.RPM]
    val inAlert = rpm != null && rpm >= AlertRpm
    Card(modifier) {
        Text("Rotação do motor", color = Muted, fontSize = 14.sp)
        val number = rpm?.let { String.format(Portuguese, "%,d", it.roundToInt()) } ?: "—"
        Readout(number, "RPM", if (compact) 66 else 84, if (inAlert) Red else Mint)
        HorizontalGauge((rpm ?: 0.0) / GaugeMaxRpm, 28, rpm = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", color = Muted, fontSize = 11.sp)
            Text("3.000", color = Muted, fontSize = 11.sp)
            Text("6.000", color = if (inAlert) Red else Muted, fontSize = 11.sp)
            Text("7.000", color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun Consumption(state: HudState, compact: Boolean, reset: () -> Unit, modifier: Modifier) {
    Card(modifier) {
        Text("Consumo", color = Muted, fontSize = 14.sp)
        val numberSize = if (compact) 39 else 48
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            maxItemsInEachRow = 2,
        ) {
            Column {
                Text("Instantâneo", color = Muted, fontSize = 12.sp)
                Readout(format(state.instant), "km/L", numberSize, Mint)
            }
            Column {
                Text("Médio", color = Muted, fontSize = 12.sp)
                Readout(format(state.average), "km/L", numberSize, Mint)
            }
        }
        TextButton(onClick = reset, enabled = state.average != null) { Text("Zerar médias") }
    }
}

@Composable
private fun Load(value: Double?, numberSize: Int, modifier: Modifier) {
    Card(modifier) {
        Text("Carga calculada", color = Muted, fontSize = 13.sp)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= (144 * LocalDensity.current.fontScale).dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { HorizontalGauge((value ?: 0.0) / 100, 10) }
                    Readout(format(value, 0), "%", numberSize, Ink)
                }
            } else {
                Column {
                    Readout(format(value, 0), "%", numberSize, Ink)
                    HorizontalGauge((value ?: 0.0) / 100, 10)
                }
            }
        }
    }
}

@Composable
private fun Metric(
    label: String,
    value: Double?,
    unit: String,
    fontSize: Int,
    modifier: Modifier,
    decimals: Int = 1,
    signed: Boolean = false,
    emphasis: Boolean = false,
    detail: @Composable () -> Unit = {},
) {
    Card(modifier) {
        Text(label, color = Muted, fontSize = 13.sp)
        Readout(format(value, decimals, signed), unit, fontSize, if (emphasis) Mint else Ink)
        detail()
    }
}

@Composable
private fun Card(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = CardColor) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
    }
}

@Composable
private fun Readout(value: String, unit: String, size: Int, color: Color) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            value,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Black,
            fontSize = size.sp,
            lineHeight = (size + 3).sp,
            color = if (value == "—") Muted else color,
        )
        if (unit.isNotEmpty()) {
            Text(unit, Modifier.align(Alignment.Bottom).padding(bottom = 4.dp), color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun HorizontalGauge(fraction: Double, segments: Int, rpm: Boolean = false) {
    Canvas(Modifier.fillMaxWidth().height(if (rpm) 13.dp else 8.dp)) {
        val gap = (if (rpm) 3.dp else 2.dp).toPx()
        val segmentWidth = (size.width - gap * (segments - 1)) / segments
        if (segmentWidth <= 0f) return@Canvas
        val corner = CornerRadius(2.dp.toPx())
        val filled = fraction.coerceIn(0.0, 1.0) * segments
        for (index in 0 until segments) {
            val origin = Offset(index * (segmentWidth + gap), 0f)
            drawRoundRect(Track, origin, Size(segmentWidth, size.height), corner)
            val amount = (filled - index).coerceIn(0.0, 1.0).toFloat()
            if (amount == 0f) continue
            val segmentRpm = index.toFloat() * GaugeMaxRpm / segments
            val color = if (rpm && segmentRpm >= AlertRpm) {
                lerp(WarmRed, Red, ((segmentRpm - AlertRpm) / (GaugeMaxRpm - AlertRpm)).coerceIn(0f, 1f))
            } else Mint
            drawRoundRect(color, origin, Size(segmentWidth * amount, size.height), corner)
        }
    }
}

private fun format(value: Double?, decimals: Int = 1, signed: Boolean = false): String {
    if (value == null) return "—"
    val prefix = if (signed) "+" else ""
    return String.format(Portuguese, "%$prefix.${decimals}f", value)
}
