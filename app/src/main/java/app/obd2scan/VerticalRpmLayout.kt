package app.obd2scan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

private val VerticalRpmYellow = Color(0xFFFFD600)
private const val VERTICAL_RPM_FLARE_START = 4500f
private const val VERTICAL_RPM_FLARE_FACTOR = 1.05f

@Composable
internal fun VerticalRpmClusterLayout(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    pagerState: PagerState,
    onConnect: () -> Unit,
    onExit: () -> Unit,
    onDisconnect: () -> Unit,
    onSimulate: () -> Unit,
    onResetAverage: () -> Unit,
    onToggleRecording: () -> Unit,
    onSelectBackground: (String) -> Boolean,
    onSetStrongBorders: (Boolean) -> Unit,
    onSetVerticalRpmLayout: (Boolean) -> Unit,
    onAdjustShiftRpm: (Int) -> Unit,
    onResetThemeDefaults: () -> Unit,
    onScanPids: () -> Unit,
    onSetPid: (Signal, Int?) -> Unit,
) {
    val pad = ui.dp(10f)
    val gap = ui.dp(7f)
    val sidebarWidth = ui.dp(if (ui.isLandscape) 94f else 74f)

    Row(
        Modifier
            .fillMaxSize()
            .padding(pad),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            VerticalLayoutHeaderStrip(
                state = state,
                currentPage = pagerState.currentPage,
                pageCount = ScreenTitles.size,
                palette = palette,
                ui = ui,
                onConnect = onConnect,
                onToggleRecording = onToggleRecording,
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { page ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = ui.dp(1f)),
                ) {
                    when (page) {
                        0 -> VerticalDirecaoScreen(state, palette, ui, onResetAverage, showPedalBar = false)
                        1 -> VerticalDirecaoScreen(state, palette, ui, onResetAverage, showPedalBar = true)
                        2 -> VerticalMecanicaScreen(state, palette, ui)
                        3 -> SensoresScreen(state, palette, ui)
                        else -> ConfigScreen(
                            state = state,
                            palette = palette,
                            ui = ui,
                            onConnect = onConnect,
                            onExit = onExit,
                            onDisconnect = onDisconnect,
                            onSimulate = onSimulate,
                            onSelectBackground = onSelectBackground,
                            onSetStrongBorders = onSetStrongBorders,
                            onSetVerticalRpmLayout = onSetVerticalRpmLayout,
                            onAdjustShiftRpm = onAdjustShiftRpm,
                            onResetThemeDefaults = onResetThemeDefaults,
                            onScanPids = onScanPids,
                            onSetPid = onSetPid,
                        )
                    }
                }
            }
        }

        Box(
            Modifier
                .width(1.5.dp)
                .fillMaxHeight()
                .background(palette.border),
        )

        VerticalRpmSidebar(
            state = state,
            palette = palette,
            ui = ui,
            modifier = Modifier
                .width(sidebarWidth)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun VerticalRpmSidebar(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val rpm = state.values[Signal.RPM]
    val rpmText = rpm?.let { String.format(Portuguese, "%,d", it.roundToInt()) } ?: "—"
    val rpmColor = when {
        rpm == null -> palette.muted
        rpm >= state.shiftLightRpm -> palette.red
        palette.isDayPalette -> Color(0xFFB45309)
        else -> VerticalRpmYellow
    }
    val shiftLabel = String.format(Locale.US, "SHF %.1f", state.shiftLightRpm / 1000.0)
    val scaleTicks = listOf(7.0f to "7", 5.8f to "5.8", 4.5f to "4.5", 3.0f to "3", 1.5f to "1.5", 0.0f to "0")

    Column(
        modifier.padding(start = ui.dp(4f)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ui.dp(4f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HudText(
                text = rpmText,
                color = rpmColor,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Black,
                fontSize = ui.sp(if (ui.isLandscape) 20f else 15.5f),
                maxLines = 1,
                style = tabularTextStyle(),
            )
            HudText(
                text = "RPM",
                color = palette.muted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = ui.sp(8.5f),
                maxLines = 1,
            )
        }

        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ui.dp(3f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(
                Modifier
                    .width(ui.dp(20f))
                    .fillMaxHeight()
                    .padding(vertical = ui.dp(4f)),
            ) {
                val trackHeight = maxHeight
                val labelHeight = ui.dp(11f)
                for ((tickValue, label) in scaleTicks) {
                    val fraction = (tickValue * 1000f / GAUGE_MAX_RPM).coerceIn(0f, 1f)
                    val yOffset = ((trackHeight - labelHeight) * (1f - fraction)).coerceAtLeast(0.dp)
                    val tickColor = when {
                        tickValue * 1000f >= state.shiftLightRpm -> palette.red
                        tickValue >= 5.5f -> if (palette.isDayPalette) Color(0xFFB45309) else VerticalRpmYellow
                        tickValue == 4.5f -> palette.ink
                        else -> palette.muted
                    }
                    HudText(
                        text = label,
                        color = tickColor,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (tickValue >= 4.5f) FontWeight.Bold else FontWeight.Medium,
                        fontSize = ui.sp(8f),
                        maxLines = 1,
                        style = tabularTextStyle(),
                        modifier = Modifier
                            .offset(y = yOffset)
                            .height(labelHeight),
                    )
                }
            }

            VerticalRpmBarCanvas(
                rpm = rpm ?: 0.0,
                shiftRpm = state.shiftLightRpm,
                palette = palette,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = ui.dp(4f)),
            )
        }

        HudText(
            text = shiftLabel,
            color = if (palette.isDayPalette) Color(0xFFB45309) else VerticalRpmYellow,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(8f),
            maxLines = 1,
            style = tabularTextStyle(),
        )
    }
}

@Composable
private fun VerticalRpmBarCanvas(
    rpm: Double,
    shiftRpm: Int,
    palette: HudPalette,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val expandedW = size.width
        val baseW = expandedW / VERTICAL_RPM_FLARE_FACTOR
        if (expandedW <= 0f || size.height <= 0f) return@Canvas

        val lowLeft = size.width - baseW
        val highLeft = 0f

        val splitFraction = (VERTICAL_RPM_FLARE_START / GAUGE_MAX_RPM).coerceIn(0f, 1f)
        val splitY = size.height * (1f - splitFraction)

        val shiftFraction = (shiftRpm.toFloat() / GAUGE_MAX_RPM).coerceIn(0.35f, 0.98f)
        val shiftY = size.height * (1f - shiftFraction)

        val baseTrack = if (palette.isDayPalette) Color(0xFFC5D0DA) else palette.track
        val redTrack = palette.red.copy(alpha = 0.24f)
        val yellowFill = if (palette.isDayPalette) Color(0xFFEAB308) else VerticalRpmYellow

        fun drawBand(topY: Float, bottomY: Float, left: Float, width: Float, color: Color) {
            val h = bottomY - topY
            if (h > 0.5f) {
                drawRect(
                    color = color,
                    topLeft = Offset(left, topY),
                    size = Size(width, h),
                )
            }
        }

        // Background track: 0..4500 at baseW, >4500 at baseW * 1.05 anchored on the right
        drawBand(splitY, size.height, lowLeft, baseW, baseTrack)
        if (shiftY < splitY) {
            drawBand(shiftY, splitY, highLeft, expandedW, baseTrack)
            drawBand(0f, shiftY, highLeft, expandedW, redTrack)
        } else {
            drawBand(0f, splitY, highLeft, expandedW, redTrack)
        }

        // Continuous solid fill up to current RPM
        val rpmFraction = (rpm.toFloat() / GAUGE_MAX_RPM).coerceIn(0f, 1f)
        val fillY = size.height * (1f - rpmFraction)

        if (fillY < size.height) {
            // Low band [splitY, size.height]
            val lowTop = maxOf(fillY, splitY)
            if (lowTop < size.height) {
                val yellowTop = maxOf(lowTop, shiftY)
                drawBand(yellowTop, size.height, lowLeft, baseW, yellowFill)
                if (lowTop < shiftY) {
                    drawBand(lowTop, minOf(shiftY, size.height), lowLeft, baseW, palette.red)
                }
            }

            // High band [0f, splitY] (5% wider to the left)
            if (fillY < splitY) {
                val yellowTop = maxOf(fillY, shiftY)
                if (yellowTop < splitY) {
                    drawBand(yellowTop, splitY, highLeft, expandedW, yellowFill)
                }
                if (fillY < shiftY) {
                    drawBand(fillY, minOf(shiftY, splitY), highLeft, expandedW, palette.red)
                }
            }
        }

        // Shift light threshold line
        val markerY = shiftY.coerceIn(1.5.dp.toPx(), size.height - 1.5.dp.toPx())
        val markerLeft = (highLeft - 4.dp.toPx()).coerceAtLeast(0f)
        drawRoundRect(
            color = palette.red,
            topLeft = Offset(markerLeft, markerY - 1.5.dp.toPx()),
            size = Size(size.width - markerLeft, 3.dp.toPx()),
            cornerRadius = CornerRadius(1.5.dp.toPx()),
        )
    }
}

@Composable
private fun VerticalLayoutHeaderStrip(
    state: HudState,
    currentPage: Int,
    pageCount: Int,
    palette: HudPalette,
    ui: UiScale,
    onConnect: () -> Unit,
    onToggleRecording: () -> Unit,
) {
    val isLive = state.mode == HudState.Mode.Connected
    val ledColor = if (isLive) palette.liveLed else palette.idleLed

    Row(
        Modifier
            .fillMaxWidth()
            .height(ui.dp(26f))
            .padding(horizontal = ui.dp(2f)),
        horizontalArrangement = Arrangement.spacedBy(ui.dp(8f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ui.dp(6f)),
            modifier = Modifier.weight(1f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isLive) {
                    Box(
                        Modifier
                            .size(ui.dp(14f))
                            .clip(CircleShape)
                            .background(ledColor.copy(alpha = 0.25f)),
                    )
                }
                Box(
                    Modifier
                        .size(ui.dp(8.5f))
                        .clip(CircleShape)
                        .background(ledColor),
                )
            }
            HudText(
                text = ScreenTitles.getOrElse(currentPage) { "DIREÇÃO" },
                color = palette.ink,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.ExtraBold,
                fontSize = ui.sp(12f),
                letterSpacing = ui.sp(1.4f),
                maxLines = 1,
            )
            if (state.hasGpsFix) {
                HudText(
                    text = "GPS",
                    color = palette.green,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = ui.sp(9f),
                    maxLines = 1,
                )
            }
            state.message?.let { msg ->
                HudText(
                    text = msg,
                    color = palette.red,
                    fontFamily = FontFamily.Monospace,
                    fontSize = ui.sp(9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ui.dp(7f)),
        ) {
            when {
                state.isActivelyRecording -> {
                    val recShape = RoundedCornerShape(ui.dp(6f))
                    Box(
                        Modifier
                            .clip(recShape)
                            .background(RecBgActive)
                            .border(1.dp, RecBorderActive, recShape)
                            .padding(horizontal = ui.dp(8f), vertical = ui.dp(3f)),
                    ) {
                        HudText(
                            text = "● GRAVANDO",
                            color = Color(0xFFFF2A2A),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = ui.sp(8.8f),
                            letterSpacing = ui.sp(0.6f),
                            maxLines = 1,
                        )
                    }
                }
                state.mode == HudState.Mode.Disconnected || state.mode == HudState.Mode.Simulation -> {
                    val chipShape = RoundedCornerShape(ui.dp(6f))
                    Box(
                        Modifier
                            .clip(chipShape)
                            .background(palette.cardAlt)
                            .border(1.dp, palette.border, chipShape)
                            .clickable(onClick = onConnect)
                            .padding(horizontal = ui.dp(9f), vertical = ui.dp(3f)),
                    ) {
                        HudText(
                            text = "CONECTAR OBD",
                            color = palette.green,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = ui.sp(8.8f),
                            letterSpacing = ui.sp(0.6f),
                            maxLines = 1,
                        )
                    }
                }
                state.mode == HudState.Mode.Connecting -> {
                    val chipShape = RoundedCornerShape(ui.dp(6f))
                    Box(
                        Modifier
                            .alpha(0.5f)
                            .clip(chipShape)
                            .background(palette.cardAlt)
                            .border(1.dp, palette.border, chipShape)
                            .padding(horizontal = ui.dp(9f), vertical = ui.dp(3f)),
                    ) {
                        HudText(
                            text = "CONECTANDO...",
                            color = palette.muted,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = ui.sp(8.8f),
                            letterSpacing = ui.sp(0.6f),
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(ui.dp(4.5f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (index in 0 until pageCount) {
                    val active = index == currentPage
                    Box(
                        Modifier
                            .width(if (active) ui.dp(15f) else ui.dp(5f))
                            .height(ui.dp(5f))
                            .clip(CircleShape)
                            .background(if (active) palette.ink else palette.muted.copy(alpha = 0.38f)),
                    )
                }
            }

            RecCompactButton(
                isRecording = state.isActivelyRecording,
                hasError = state.recordingError && state.mode != HudState.Mode.Simulation,
                enabled = state.mode != HudState.Mode.Simulation,
                ui = ui,
                onClick = onToggleRecording,
            )
        }
    }
}

@Composable
private fun RecCompactButton(
    isRecording: Boolean,
    hasError: Boolean,
    enabled: Boolean,
    ui: UiScale,
    onClick: () -> Unit,
) {
    val bg = when {
        hasError -> Color(0xFF28120A)
        isRecording -> RecBgActive
        else -> RecBgIdle
    }
    val borderColor = when {
        hasError -> Color(0xFFFF8C00)
        isRecording -> RecBorderActive
        else -> RecBorderIdle
    }
    val dotColor = when {
        hasError -> Color(0xFFFFD600)
        isRecording -> RecBorderActive
        else -> Color(0xFF6B7785)
    }
    val textColor = when {
        hasError -> Color(0xFFFFD600)
        isRecording -> Color(0xFFFF4D4D)
        else -> Color(0xFF6B7785)
    }
    val shape = RoundedCornerShape(ui.dp(6f))

    Row(
        Modifier
            .height(ui.dp(24f))
            .clip(shape)
            .background(bg)
            .border(1.2.dp, borderColor, shape)
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = ui.dp(8f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ui.dp(4.5f)),
    ) {
        Box(
            Modifier
                .size(ui.dp(6.5f))
                .clip(CircleShape)
                .background(dotColor),
        )
        HudText(
            text = if (hasError) "ERR" else "REC",
            color = textColor,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(8.8f),
            letterSpacing = ui.sp(0.5f),
            maxLines = 1,
        )
    }
}

@Composable
private fun VerticalDirecaoScreen(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onResetAverage: () -> Unit,
    showPedalBar: Boolean = false,
) {
    val gap = ui.dp(7f)
    if (ui.isLandscape) {
        val landscapeContent: @Composable (Modifier) -> Unit = { contentModifier ->
            Row(
                contentModifier,
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                Column(
                    Modifier
                        .weight(0.95f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    AdvanceCard(state, palette, ui, Modifier.weight(1f).fillMaxWidth())
                    CoolantNumberCard(state, palette, ui, Modifier.weight(1f).fillMaxWidth())
                    LoadSegmentedCard(state, palette, ui, Modifier.weight(1f).fillMaxWidth())
                }
                CenterStageCard(
                    state = state,
                    palette = palette,
                    ui = ui,
                    modifier = Modifier
                        .weight(1.26f)
                        .fillMaxHeight(),
                    showMapInsteadOfRpm = true,
                )
                Column(
                    Modifier
                        .weight(1.06f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    LambdaClusterCard(state, palette, ui, Modifier.weight(1f).fillMaxWidth())
                    ConsumptionClusterCard(state, palette, ui, onResetAverage, Modifier.weight(1.15f).fillMaxWidth())
                }
            }
        }
        if (showPedalBar) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                VerticalPedalSidebar(
                    state = state,
                    palette = palette,
                    ui = ui,
                    modifier = Modifier
                        .width(ui.dp(46f))
                        .fillMaxHeight(),
                )
                Box(
                    Modifier
                        .width(1.5.dp)
                        .fillMaxHeight()
                        .background(palette.border),
                )
                landscapeContent(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            landscapeContent(Modifier.fillMaxSize())
        }
    } else {
        DirecaoScreen(
            state = state,
            palette = palette,
            ui = ui,
            onResetAverage = onResetAverage,
            showPedalBar = showPedalBar,
            showMapInsteadOfRpm = true,
        )
    }
}

@Composable
private fun VerticalMecanicaScreen(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
) {
    val gap = ui.dp(7f)
    if (ui.isLandscape) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(
                Modifier
                    .weight(0.96f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                FuelTrimCard("STFT · CURTO PRAZO", state.pidLabel(Signal.Stft), state.values[Signal.Stft], palette, ui, Modifier.weight(1f).fillMaxHeight())
                FuelTrimCard("LTFT · LONGO PRAZO", state.pidLabel(Signal.Trim), state.values[Signal.Trim], palette, ui, Modifier.weight(1f).fillMaxHeight())
                TpsWedgeCard(state, palette, ui, Modifier.weight(1.12f).fillMaxHeight())
            }
            Row(
                Modifier
                    .weight(1.04f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                O2SensorCard("O2 PRÉ-CAT · B1S1", state.pidLabel(Signal.O2PreCat), state.values[Signal.O2PreCat], palette, ui, Modifier.weight(1f).fillMaxHeight())
                O2SensorCard("O2 PÓS-CAT · B1S2", state.pidLabel(Signal.O2PostCat), state.values[Signal.O2PostCat], palette, ui, Modifier.weight(1f).fillMaxHeight())
                EthanolSplitCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
                BarometricAtmCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        MecanicaScreen(state, palette, ui)
    }
}
