package app.obd2scan

import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal const val GAUGE_MAX_RPM = 7000
internal val Portuguese = Locale.forLanguageTag("pt-BR")
internal val ScreenTitles = listOf("DIREÇÃO", "DIREÇÃO · PEDAL", "MECÂNICA", "SENSORES", "CONFIG")

internal val RecBgActive = Color(0xFF1B0B0B)
internal val RecBorderActive = Color(0xFFFF2A2A)
internal val RecBgIdle = Color(0xFF12161A)
internal val RecBorderIdle = Color(0xFF475569)

/**
 * Viewport-proportional metric helper guaranteeing 100% zero-scroll scaling across
 * portrait, landscape, phones, and automotive head-units regardless of system fontScale.
 */
internal class UiScale(
    val isLandscape: Boolean,
    val factor: Float,
    private val density: Density,
) {
    fun dp(base: Float): Dp = (base * factor).dp
    fun sp(base: Float): TextUnit = with(density) { (base * factor).dp.toSp() }
}

@Composable
internal fun ObdTheme(
    backgroundHex: String = ThemePreset.Carbon.hex,
    strongBorders: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = remember(backgroundHex, strongBorders) {
        paletteForBackground(backgroundHex, strongBorders)
    }
    val scheme = if (palette.isDayPalette) {
        lightColorScheme(
            primary = palette.green,
            background = palette.background,
            surface = palette.card,
            onSurface = palette.ink,
        )
    } else {
        darkColorScheme(
            primary = palette.green,
            background = palette.background,
            surface = palette.card,
            onSurface = palette.ink,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
internal fun Hud(
    state: HudState,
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
    if (state.mode == HudState.Mode.Splash) {
        SplashScreen(
            state = state,
            onConnect = onConnect,
            onSimulate = onSimulate,
        )
        return
    }

    val palette = remember(state.backgroundHex, state.strongBorders) {
        paletteForBackground(state.backgroundHex, state.strongBorders)
    }
    val pagerState = rememberPagerState(pageCount = { ScreenTitles.size })

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            val density = LocalDensity.current
            val isLandscape = maxWidth >= maxHeight * 1.12f
            val rawFactor = if (isLandscape) {
                minOf(maxWidth / 800.dp, maxHeight / 360.dp)
            } else {
                minOf(maxWidth / 380.dp, maxHeight / 720.dp)
            }
            val ui = remember(isLandscape, rawFactor, density) {
                UiScale(
                    isLandscape = isLandscape,
                    factor = rawFactor.coerceIn(0.62f, 1.42f),
                    density = density,
                )
            }
            val pad = ui.dp(10f)
            val gap = ui.dp(7f)

            if (state.verticalRpmLayout) {
                VerticalRpmClusterLayout(
                    state = state,
                    palette = palette,
                    ui = ui,
                    pagerState = pagerState,
                    onConnect = onConnect,
                    onExit = onExit,
                    onDisconnect = onDisconnect,
                    onSimulate = onSimulate,
                    onResetAverage = onResetAverage,
                    onToggleRecording = onToggleRecording,
                    onSelectBackground = onSelectBackground,
                    onSetStrongBorders = onSetStrongBorders,
                    onSetVerticalRpmLayout = onSetVerticalRpmLayout,
                    onAdjustShiftRpm = onAdjustShiftRpm,
                    onResetThemeDefaults = onResetThemeDefaults,
                    onScanPids = onScanPids,
                    onSetPid = onSetPid,
                )
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(pad),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    TopRpmAndRecBar(
                        state = state,
                        palette = palette,
                        ui = ui,
                        onToggleRecording = onToggleRecording,
                    )
                    if (state.isActivelyRecording) {
                        RecordingIndicator(ui)
                    } else if (state.mode == HudState.Mode.Disconnected || state.mode == HudState.Mode.Simulation) {
                        ConnectObdButton(label = "CONECTAR OBD", enabled = true, palette = palette, ui = ui, onClick = onConnect)
                    } else if (state.mode == HudState.Mode.Connecting) {
                        ConnectObdButton(label = "CONECTANDO...", enabled = false, palette = palette, ui = ui, onClick = {})
                    }
                    StatusStrip(
                        state = state,
                        currentPage = pagerState.currentPage,
                        pageCount = ScreenTitles.size,
                        palette = palette,
                        ui = ui,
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
                                0 -> DirecaoScreen(state, palette, ui, onResetAverage, showPedalBar = false)
                                1 -> DirecaoScreen(state, palette, ui, onResetAverage, showPedalBar = true)
                                2 -> MecanicaScreen(state, palette, ui)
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
            }
        }

        ShiftLightWhenActive(state)
    }
}

// ============================================================================
// 09 · Splash · 3s
// ============================================================================

@Composable
private fun SplashScreen(
    state: HudState,
    onConnect: () -> Unit,
    onSimulate: () -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val minDim = minOf(maxWidth, maxHeight)
        val scale = (minDim / 360.dp).coerceIn(0.68f, 1.35f)
        val ui = remember(scale, density) { UiScale(maxWidth >= maxHeight, scale, density) }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ui.dp(18f)),
            modifier = Modifier.padding(ui.dp(24f)),
        ) {
            Image(
                painter = painterResource(R.drawable.ic_vw_logo),
                contentDescription = "OBD2 Scan",
                modifier = Modifier.size(ui.dp(96f)),
            )

            Box(
                Modifier
                    .width(ui.dp(176f))
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color(0xFF1F252C)),
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(state.splashProgress.coerceIn(0f, 1f))
                        .background(Color.White),
                )
            }

            HudText(
                text = state.splashStatus.uppercase(Portuguese),
                color = Color(0xFF7D8A97),
                fontFamily = FontFamily.Monospace,
                fontSize = ui.sp(10.5f),
                letterSpacing = ui.sp(0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = tabularTextStyle(),
            )

            if (state.splashFallback) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(ui.dp(10f)),
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(ui.dp(8f)))
                            .background(Color(0xFF11161C))
                            .border(1.dp, Color(0xFF394450), RoundedCornerShape(ui.dp(8f)))
                            .clickable(onClick = onConnect)
                            .padding(horizontal = ui.dp(20f), vertical = ui.dp(10f)),
                    ) {
                        HudText(
                            text = "CONECTAR BLUETOOTH",
                            color = Color(0xFFF2F7FA),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = ui.sp(11.5f),
                            letterSpacing = ui.sp(1.0f),
                        )
                    }
                    HudText(
                        text = "Entrar em simulação",
                        color = Color(0xFF8C9AA6),
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = ui.sp(12f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(ui.dp(6f)))
                            .clickable(onClick = onSimulate)
                            .padding(horizontal = ui.dp(12f), vertical = ui.dp(5f)),
                    )
                }
            }
        }
    }
}

// ============================================================================
// Shared Top Chrome: White RPM Bar + Square REC Button + Pure LED Status Strip
// ============================================================================

@Composable
private fun TopRpmAndRecBar(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onToggleRecording: () -> Unit,
) {
    val rpm = state.values[Signal.RPM] ?: 0.0
    val barBlockHeight = ui.dp(38f)
    val shiftLabel = String.format(Locale.US, "%.1f SHIFT", state.shiftLightRpm / 1000.0)

    Row(
        Modifier
            .fillMaxWidth()
            .height(barBlockHeight),
        horizontalArrangement = Arrangement.spacedBy(ui.dp(8f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(ui.dp(8f)))
                .background(palette.card)
                .border(1.dp, palette.border, RoundedCornerShape(ui.dp(8f)))
                .padding(horizontal = ui.dp(10f), vertical = ui.dp(5f)),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            RpmTopBarCanvas(
                rpm = rpm,
                shiftRpm = state.shiftLightRpm,
                palette = palette,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ui.dp(13f)),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScaleLabel("0", palette.muted, ui)
                ScaleLabel("2", palette.muted, ui)
                ScaleLabel("4", palette.muted, ui)
                HudText(
                    text = shiftLabel,
                    color = if (palette.isDayPalette) Color(0xFFB45309) else palette.shiftYellow,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = ui.sp(9.5f),
                    maxLines = 1,
                    style = tabularTextStyle(),
                )
                ScaleLabel("7K", palette.red, ui)
            }
        }

        RecSquareButton(
            isRecording = state.isActivelyRecording,
            hasError = state.recordingError && state.mode != HudState.Mode.Simulation,
            enabled = state.mode != HudState.Mode.Simulation,
            size = barBlockHeight,
            ui = ui,
            onClick = onToggleRecording,
        )
    }
}

@Composable
private fun ConnectObdButton(
    label: String,
    enabled: Boolean,
    palette: HudPalette,
    ui: UiScale,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(ui.dp(6f))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .alpha(if (enabled) 1f else 0.5f)
                .clip(shape)
                .background(palette.cardAlt)
                .border(1.dp, palette.border, shape)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = ui.dp(14f), vertical = ui.dp(2.5f)),
        ) {
            HudText(
                text = label,
                color = if (enabled) palette.green else palette.muted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(9.5f),
                letterSpacing = ui.sp(0.8f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RecordingIndicator(ui: UiScale) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        HudText(
            text = "● GRAVANDO",
            color = Color(0xFFFF2A2A),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(10f),
            letterSpacing = ui.sp(0.8f),
        )
    }
}

@Composable
private fun ScaleLabel(text: String, color: Color, ui: UiScale) {
    HudText(
        text = text,
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = ui.sp(9f),
        maxLines = 1,
        style = tabularTextStyle(),
    )
}

@Composable
private fun RpmTopBarCanvas(
    rpm: Double,
    shiftRpm: Int,
    palette: HudPalette,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val segments = 36
        val gap = 2.5.dp.toPx()
        val segWidth = (size.width - gap * (segments - 1)) / segments
        if (segWidth <= 0f) return@Canvas
        val corner = CornerRadius(2.dp.toPx())
        val filled = (rpm / GAUGE_MAX_RPM).coerceIn(0.0, 1.0) * segments
        val shiftFraction = (shiftRpm.toFloat() / GAUGE_MAX_RPM).coerceIn(0.4f, 0.98f)

        for (i in 0 until segments) {
            val segStartRpm = i.toFloat() * GAUGE_MAX_RPM / segments
            val inRedZone = segStartRpm >= shiftRpm
            val origin = Offset(i * (segWidth + gap), 0f)
            val trackColor = if (inRedZone) palette.red.copy(alpha = 0.22f) else palette.track
            drawRoundRect(trackColor, origin, Size(segWidth, size.height), corner)

            val amount = (filled - i).coerceIn(0.0, 1.0).toFloat()
            if (amount > 0f) {
                val activeColor = if (inRedZone) palette.red else palette.ink
                drawRoundRect(activeColor, origin, Size(segWidth * amount, size.height), corner)
            }
        }

        val markerX = (size.width * shiftFraction).coerceIn(1f, size.width - 2f)
        drawLine(
            color = palette.shiftYellow,
            start = Offset(markerX, -1.dp.toPx()),
            end = Offset(markerX, size.height + 1.dp.toPx()),
            strokeWidth = 2.2.dp.toPx(),
        )
    }
}

@Composable
private fun RecSquareButton(
    isRecording: Boolean,
    hasError: Boolean,
    enabled: Boolean,
    size: Dp,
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
    val shape = RoundedCornerShape(ui.dp(8f))

    Column(
        Modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .border(1.2.dp, borderColor, shape)
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = ui.dp(5f)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        Box(
            Modifier
                .size(ui.dp(8f))
                .clip(CircleShape)
                .background(dotColor),
        )
        HudText(
            text = if (hasError) "ERR" else "REC",
            color = textColor,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(9f),
            letterSpacing = ui.sp(0.5f),
            maxLines = 1,
        )
    }
}

@Composable
private fun StatusStrip(
    state: HudState,
    currentPage: Int,
    pageCount: Int,
    palette: HudPalette,
    ui: UiScale,
) {
    val isLive = state.mode == HudState.Mode.Connected
    val ledColor = if (isLive) palette.liveLed else palette.idleLed

    Row(
        Modifier
            .fillMaxWidth()
            .height(ui.dp(20f))
            .padding(horizontal = ui.dp(2f)),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ui.dp(7f)),
            modifier = Modifier.weight(1f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isLive) {
                    Box(
                        Modifier
                            .size(ui.dp(15f))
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
                fontSize = ui.sp(12.5f),
                letterSpacing = ui.sp(1.5f),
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
                    fontSize = ui.sp(9.5f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(ui.dp(5f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (index in 0 until pageCount) {
                val active = index == currentPage
                Box(
                    Modifier
                        .width(if (active) ui.dp(16f) else ui.dp(5.5f))
                        .height(ui.dp(5.5f))
                        .clip(CircleShape)
                        .background(if (active) palette.ink else palette.muted.copy(alpha = 0.38f)),
                )
            }
        }
    }
}

// ============================================================================
// 07 · Screen 1: DIREÇÃO (Cluster Racing)
// ============================================================================

@Composable
internal fun DirecaoScreen(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onResetAverage: () -> Unit,
    showPedalBar: Boolean = false,
    showMapInsteadOfRpm: Boolean = false,
) {
    val gap = ui.dp(7f)
    val content: @Composable (Modifier) -> Unit = { contentModifier ->
        if (ui.isLandscape) {
            Row(
                contentModifier,
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                Column(
                    Modifier
                        .weight(1f)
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
                        .weight(1.32f)
                        .fillMaxHeight(),
                    showMapInsteadOfRpm = showMapInsteadOfRpm,
                )
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    LambdaClusterCard(state, palette, ui, Modifier.weight(1.05f).fillMaxWidth())
                    ConsumptionClusterCard(state, palette, ui, onResetAverage, Modifier.weight(1.25f).fillMaxWidth())
                }
            }
        } else {
            Column(
                contentModifier,
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                CenterStageCard(
                    state = state,
                    palette = palette,
                    ui = ui,
                    modifier = Modifier
                        .weight(1.35f)
                        .fillMaxWidth(),
                    showMapInsteadOfRpm = showMapInsteadOfRpm,
                )
                Row(
                    Modifier
                        .weight(0.95f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    AdvanceCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
                    CoolantNumberCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
                }
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    LoadSegmentedCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
                    LambdaClusterCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
                }
                ConsumptionClusterCard(
                    state = state,
                    palette = palette,
                    ui = ui,
                    onResetAverage = onResetAverage,
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxWidth(),
                )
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
                    .width(ui.dp(if (ui.isLandscape) 46f else 38f))
                    .fillMaxHeight(),
            )
            Box(
                Modifier
                    .width(1.5.dp)
                    .fillMaxHeight()
                    .background(palette.border),
            )
            content(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        content(Modifier.fillMaxSize())
    }
}

@Composable
internal fun VerticalPedalSidebar(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val tps = state.values[Signal.TPS]
    val pctText = tps?.let { "${it.roundToInt()}%" } ?: "—"
    val fraction = ((tps ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    val fillColor = when {
        tps == null -> palette.muted
        tps >= 85.0 -> palette.red
        tps >= 55.0 -> Color(0xFFFFD600)
        else -> palette.green
    }
    val trackColor = if (palette.isDayPalette) Color(0xFFC5D0DA) else palette.track

    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ui.dp(4f)),
    ) {
        HudText(
            text = pctText,
            color = if (tps == null) palette.muted else palette.ink,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Black,
            fontSize = ui.sp(if (ui.isLandscape) 13f else 11.5f),
            maxLines = 1,
            softWrap = false,
            style = tabularTextStyle(),
        )
        Canvas(
            Modifier
                .weight(1f)
                .width(ui.dp(if (ui.isLandscape) 16f else 13f))
                .padding(vertical = ui.dp(2f)),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val radius = CornerRadius(size.width * 0.28f, size.width * 0.28f)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = radius,
            )
            val fillHeight = size.height * fraction
            if (fillHeight > 0.5f) {
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(0f, size.height - fillHeight),
                    size = Size(size.width, fillHeight),
                    cornerRadius = radius,
                )
            }
        }
        HudText(
            text = "PEDAL",
            color = palette.muted,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(8.2f),
            letterSpacing = ui.sp(0.5f),
            maxLines = 1,
        )
    }
}

@Composable
internal fun CenterStageCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
    showMapInsteadOfRpm: Boolean = false,
) {
    val speed = state.values[Signal.Speed]
    val rpm = state.values[Signal.RPM]
    val rpmColor = when {
        rpm == null -> palette.muted
        rpm >= state.shiftLightRpm -> palette.red
        rpm < 400.0 -> palette.blue
        else -> palette.green
    }
    val mapKpa = state.values[Signal.MAP]
    val mapFraction = (((mapKpa ?: 15.0) - 15.0) / 90.0).toFloat().coerceIn(0f, 1f)
    val mapColor = when {
        mapKpa == null -> palette.muted
        mapKpa >= 92.0 -> palette.red
        mapKpa >= 72.0 -> if (palette.isDayPalette) Color(0xFFB45309) else Color(0xFFFFD600)
        else -> palette.green
    }

    HudCard(palette, ui, modifier) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            CardHeader("VELOCIDADE", state.pidLabel(Signal.Speed), palette, ui)
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(ui.dp(6f)),
            ) {
                HudText(
                    text = formatNumber(speed, 0),
                    color = if (speed == null) palette.muted else palette.ink,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Black,
                    fontSize = ui.sp(if (ui.isLandscape) 68f else 58f),
                    lineHeight = ui.sp(if (ui.isLandscape) 70f else 60f),
                    maxLines = 1,
                    softWrap = false,
                    style = tabularTextStyle(),
                )
                HudText(
                    text = "km/h",
                    color = palette.muted,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = ui.sp(13f),
                    modifier = Modifier.padding(bottom = ui.dp(8f)),
                    maxLines = 1,
                )
            }

            Box(
                Modifier
                    .fillMaxWidth(0.86f)
                    .height(1.dp)
                    .background(palette.border),
            )

            if (showMapInsteadOfRpm) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(ui.dp(4f)),
                ) {
                    HudText(
                        text = "MAP · COLETOR",
                        color = palette.muted,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = ui.sp(9.5f),
                        letterSpacing = ui.sp(1.1f),
                        maxLines = 1,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ui.dp(10f)),
                    ) {
                        val trackColor = if (palette.isDayPalette) Color(0xFFC5D0DA) else palette.track
                        Canvas(
                            Modifier
                                .width(ui.dp(12f))
                                .height(ui.dp(if (ui.isLandscape) 38f else 32f)),
                        ) {
                            if (size.width <= 0f || size.height <= 0f) return@Canvas
                            val radius = CornerRadius(size.width * 0.3f, size.width * 0.3f)
                            drawRoundRect(
                                color = trackColor,
                                topLeft = Offset.Zero,
                                size = size,
                                cornerRadius = radius,
                            )
                            val fillHeight = size.height * mapFraction
                            if (fillHeight > 0.5f) {
                                drawRoundRect(
                                    color = mapColor,
                                    topLeft = Offset(0f, size.height - fillHeight),
                                    size = Size(size.width, fillHeight),
                                    cornerRadius = radius,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(ui.dp(5f)),
                        ) {
                            HudText(
                                text = formatNumber(mapKpa, 0),
                                color = mapColor,
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Black,
                                fontSize = ui.sp(if (ui.isLandscape) 36f else 32f),
                                lineHeight = ui.sp(if (ui.isLandscape) 38f else 34f),
                                maxLines = 1,
                                softWrap = false,
                                style = tabularTextStyle(),
                            )
                            HudText(
                                text = "kPa",
                                color = palette.muted,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = ui.sp(11f),
                                modifier = Modifier.padding(bottom = ui.dp(4f)),
                                maxLines = 1,
                            )
                        }
                    }
                    val shiftChipShape = RoundedCornerShape(ui.dp(5f))
                    Box(
                        Modifier
                            .clip(shiftChipShape)
                            .background(palette.cardAlt)
                            .border(1.dp, palette.border, shiftChipShape)
                            .padding(horizontal = ui.dp(7f), vertical = ui.dp(2f)),
                    ) {
                        HudText(
                            text = String.format(Portuguese, "SHIFT · %,d RPM", state.shiftLightRpm),
                            color = palette.muted,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = ui.sp(8.2f),
                            maxLines = 1,
                            softWrap = false,
                            style = tabularTextStyle(),
                        )
                    }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HudText(
                        text = "ROTAÇÃO DO MOTOR",
                        color = palette.muted,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = ui.sp(9.5f),
                        letterSpacing = ui.sp(1.1f),
                        maxLines = 1,
                    )
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(ui.dp(5f)),
                    ) {
                        val rpmText = rpm?.let { String.format(Portuguese, "%,d", it.roundToInt()) } ?: "—"
                        HudText(
                            text = rpmText,
                            color = rpmColor,
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Black,
                            fontSize = ui.sp(if (ui.isLandscape) 38f else 34f),
                            lineHeight = ui.sp(if (ui.isLandscape) 40f else 36f),
                            maxLines = 1,
                            softWrap = false,
                            style = tabularTextStyle(),
                        )
                        HudText(
                            text = "RPM",
                            color = palette.muted,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = ui.sp(11f),
                            modifier = Modifier.padding(bottom = ui.dp(4f)),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdvanceCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val adv = state.values[Signal.Advance]
    val minTxt = state.advanceMin?.let { formatNumber(it, 1, signed = true) + "°" } ?: "—"
    val maxTxt = state.advanceMax?.let { formatNumber(it, 1, signed = true) + "°" } ?: "—"

    HudCard(palette, ui, modifier) {
        CardHeader("PONTO · AVANÇO", state.pidLabel(Signal.Advance), palette, ui)
        MetricValueRow(
            valueText = formatNumber(adv, 1, signed = true),
            unit = "°",
            valueColor = if (adv == null) palette.muted else palette.ink,
            fontSizeSp = 25f,
            palette = palette,
            ui = ui,
        )
        HudText(
            text = "MÍN $minTxt  MÁX $maxTxt",
            color = palette.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(9.2f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = tabularTextStyle(),
        )
    }
}

@Composable
internal fun CoolantNumberCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    // Strictly number only (no bar), semantic color: Blue cold, Green normal, Red overheat.
    val coolant = state.values[Signal.Coolant]
    val ambientTemp = state.values[Signal.AmbientTemp]
    val color = coolantSemanticColor(coolant, palette)
    val tag = when {
        coolant == null -> "SEM LEITURA"
        coolant < 75.0 -> "FRIO"
        coolant > 103.0 -> "ALERTA TÉRMICO"
        else -> "TEMPERATURA OK"
    }
    val extText = ambientTemp?.let { "EXT: ${it.roundToInt()}°C" } ?: "EXT: —"
    val extShape = RoundedCornerShape(ui.dp(4f))

    HudCard(palette, ui, modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(
                text = "ARREFECIMENTO",
                color = palette.muted,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(9.6f),
                letterSpacing = ui.sp(0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(ui.dp(4f)))
            Box(
                Modifier
                    .clip(extShape)
                    .background(palette.cardAlt)
                    .border(1.dp, palette.border, extShape)
                    .padding(horizontal = ui.dp(5f), vertical = ui.dp(1.5f)),
            ) {
                HudText(
                    text = extText,
                    color = if (ambientTemp == null) palette.muted else palette.ink,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = ui.sp(8.2f),
                    maxLines = 1,
                    softWrap = false,
                    style = tabularTextStyle(),
                )
            }
        }
        MetricValueRow(
            valueText = formatNumber(coolant, 0),
            unit = "°C",
            valueColor = color,
            fontSizeSp = 28f,
            palette = palette,
            ui = ui,
        )
        HudText(
            text = tag,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontSize = ui.sp(9f),
            maxLines = 1,
        )
    }
}

@Composable
internal fun LoadSegmentedCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val load = state.values[Signal.Load]
    HudCard(palette, ui, modifier) {
        CardHeader("CARGA DO MOTOR", state.pidLabel(Signal.Load), palette, ui)
        MetricValueRow(
            valueText = formatNumber(load, 0),
            unit = "%",
            valueColor = if (load == null) palette.muted else palette.ink,
            fontSizeSp = 24f,
            palette = palette,
            ui = ui,
        )
        SegmentedBar(
            fraction = ((load ?: 0.0) / 100.0).coerceIn(0.0, 1.0),
            segments = 14,
            activeColor = palette.ink,
            trackColor = palette.track,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(7f)),
        )
    }
}

@Composable
internal fun LambdaClusterCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val wideband = state.values[Signal.LambdaCurrent] ?: state.values[Signal.LambdaVoltage]
    val lambdaSignal = when {
        state.values[Signal.LambdaCurrent] != null -> Signal.LambdaCurrent
        wideband != null -> Signal.LambdaVoltage
        else -> Signal.O2PreCat
    }
    val narrowband = state.values[Signal.O2PreCat]

    // Normalize mixture onto 0f (POBRE / lean) .. 0.5f (OK / stoich) .. 1f (RICA / rich)
    val valueText: String
    val unitText: String
    val markerFraction: Float?
    val valueColor: Color

    if (wideband != null) {
        valueText = formatNumber(wideband, 2)
        unitText = "λ"
        // Wideband: 1.18 (lean -> 0f) .. 1.00 (stoich -> 0.5f) .. 0.82 (rich -> 1f)
        markerFraction = ((1.18 - wideband) / 0.36).toFloat().coerceIn(0f, 1f)
        valueColor = when {
            wideband > 1.05 -> palette.blue
            wideband < 0.95 -> palette.red
            else -> palette.green
        }
    } else if (narrowband != null) {
        valueText = formatNumber(narrowband, 2)
        unitText = "V"
        markerFraction = (narrowband / 0.95).toFloat().coerceIn(0f, 1f)
        valueColor = o2SemanticColor(narrowband, palette)
    } else {
        valueText = "—"
        unitText = "λ"
        markerFraction = null
        valueColor = palette.muted
    }

    HudCard(palette, ui, modifier) {
        CardHeader("LAMBDA · B1S1", state.pidLabel(lambdaSignal), palette, ui)
        MetricValueRow(
            valueText = valueText,
            unit = unitText,
            valueColor = valueColor,
            fontSizeSp = 26f,
            palette = palette,
            ui = ui,
        )
        ThreeZoneMixtureBar(
            markerFraction = markerFraction,
            palette = palette,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(7.5f)),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ScaleLabel("POBRE", palette.blue, ui)
            ScaleLabel("OK", palette.green, ui)
            ScaleLabel("RICA", palette.red, ui)
        }
    }
}

@Composable
internal fun ConsumptionClusterCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onResetAverage: () -> Unit,
    modifier: Modifier,
) {
    HudCard(palette, ui, modifier) {
        HudText(
            text = "CONSUMO",
            color = palette.muted,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(10f),
            letterSpacing = ui.sp(1.0f),
        )
        ConsumptionReading(
            label = "MÉDIO DA SESSÃO",
            value = state.average,
            unit = "km/L",
            fontSizeSp = if (ui.isLandscape) 36f else 32f,
            decimals = 1,
            palette = palette,
            ui = ui,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ui.dp(8f)),
        ) {
            ConsumptionReading(
                label = "INJEÇÃO",
                value = state.injectedCcPerMin,
                unit = "cc/min",
                fontSizeSp = 17f,
                decimals = 0,
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
                unitSizeSp = 8.5f,
            )
            ConsumptionReading(
                label = "INSTANTÂNEO",
                value = state.instant,
                unit = "km/L",
                fontSizeSp = 17f,
                decimals = 1,
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
                unitSizeSp = 8.5f,
            )
        }
        val canReset = state.average != null
        val buttonShape = RoundedCornerShape(ui.dp(5f))
        Box(
            Modifier
                .align(Alignment.End)
                .clip(buttonShape)
                .background(palette.cardAlt)
                .border(1.dp, palette.border, buttonShape)
                .clickable(enabled = canReset, onClick = onResetAverage)
                .padding(horizontal = ui.dp(7f), vertical = ui.dp(2.5f)),
        ) {
            HudText(
                text = "ZERAR",
                color = if (canReset) palette.ink else palette.muted.copy(alpha = 0.5f),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(8.8f),
            )
        }
    }
}

@Composable
private fun ConsumptionReading(
    label: String,
    value: Double?,
    unit: String,
    fontSizeSp: Float,
    decimals: Int,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier = Modifier,
    unitSizeSp: Float = 10.5f,
) {
    Column(modifier) {
        HudText(
            text = label,
            color = palette.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(8.5f),
        )
        MetricValueRow(
            valueText = formatNumber(value, decimals),
            unit = unit,
            valueColor = valueOrMuted(value, palette.ink, palette),
            fontSizeSp = fontSizeSp,
            palette = palette,
            ui = ui,
            unitSizeSp = unitSizeSp,
        )
    }
}

// ============================================================================
// 11 · Screen 2: MECÂNICA (Diagnóstico Rápido)
// ============================================================================

@Composable
internal fun MecanicaScreen(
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
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                FuelTrimCard("STFT · CURTO PRAZO", state.pidLabel(Signal.Stft), state.values[Signal.Stft], palette, ui, Modifier.weight(1f).fillMaxHeight())
                FuelTrimCard("LTFT · LONGO PRAZO", state.pidLabel(Signal.Trim), state.values[Signal.Trim], palette, ui, Modifier.weight(1f).fillMaxHeight())
                TpsWedgeCard(state, palette, ui, Modifier.weight(1.1f).fillMaxHeight())
            }
            Row(
                Modifier
                    .weight(1f)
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
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                FuelTrimCard("STFT · CURTO", state.pidLabel(Signal.Stft), state.values[Signal.Stft], palette, ui, Modifier.weight(1f).fillMaxHeight())
                FuelTrimCard("LTFT · LONGO", state.pidLabel(Signal.Trim), state.values[Signal.Trim], palette, ui, Modifier.weight(1f).fillMaxHeight())
            }
            TpsWedgeCard(state, palette, ui, Modifier.weight(0.95f).fillMaxWidth())
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                O2SensorCard("O2 PRÉ · B1S1", state.pidLabel(Signal.O2PreCat), state.values[Signal.O2PreCat], palette, ui, Modifier.weight(1f).fillMaxHeight())
                O2SensorCard("O2 PÓS · B1S2", state.pidLabel(Signal.O2PostCat), state.values[Signal.O2PostCat], palette, ui, Modifier.weight(1f).fillMaxHeight())
            }
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                EthanolSplitCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
                BarometricAtmCard(state, palette, ui, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
internal fun FuelTrimCard(
    title: String,
    pidHex: String,
    trim: Double?,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val color = trimSemanticColor(trim, palette)
    HudCard(palette, ui, modifier) {
        CardHeader(title, pidHex, palette, ui)
        MetricValueRow(
            valueText = formatNumber(trim, 1, signed = true),
            unit = "%",
            valueColor = color,
            fontSizeSp = 24f,
            palette = palette,
            ui = ui,
        )
        ZeroCenteredTrimBar(
            trimPct = trim,
            palette = palette,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(8f)),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScaleLabel("-25% TIRA", palette.blue, ui)
            ScaleLabel("0%", palette.green, ui)
            ScaleLabel("+25% ADIC.", palette.red, ui)
        }
    }
}

@Composable
internal fun TpsWedgeCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val tps = state.values[Signal.TPS]
    HudCard(palette, ui, modifier) {
        CardHeader("BORBOLETA · TPS", state.pidLabel(Signal.TPS), palette, ui)
        MetricValueRow(
            valueText = formatNumber(tps, 1),
            unit = "%",
            valueColor = if (tps == null) palette.muted else palette.ink,
            fontSizeSp = 25f,
            palette = palette,
            ui = ui,
        )
        WedgeBar(
            fraction = ((tps ?: 0.0) / 100.0).coerceIn(0.0, 1.0),
            activeColor = palette.ink,
            trackColor = palette.track,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(12f)),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScaleLabel("0% FECHADA", palette.muted, ui)
            ScaleLabel("100% WOT", palette.ink, ui)
        }
    }
}

@Composable
internal fun O2SensorCard(
    title: String,
    pidHex: String,
    volts: Double?,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val color = o2SemanticColor(volts, palette)
    val fraction = volts?.let { (it / 1.0).toFloat().coerceIn(0f, 1f) }
    HudCard(palette, ui, modifier) {
        CardHeader(title, pidHex, palette, ui)
        MetricValueRow(
            valueText = formatNumber(volts, 2),
            unit = "V",
            valueColor = color,
            fontSizeSp = 23f,
            palette = palette,
            ui = ui,
        )
        ThreeZoneMixtureBar(
            markerFraction = fraction,
            palette = palette,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(7.5f)),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScaleLabel("0,0V", palette.blue, ui)
            ScaleLabel("0,45V", palette.green, ui)
            ScaleLabel("1,0V", palette.red, ui)
        }
    }
}

@Composable
internal fun EthanolSplitCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val eth = state.values[Signal.Ethanol]?.coerceIn(0.0, 100.0)
    val gas = eth?.let { (100.0 - it).coerceIn(0.0, 100.0) }
    HudCard(palette, ui, modifier) {
        CardHeader("% ÁLCOOL · FLEX", state.pidLabel(Signal.Ethanol), palette, ui)
        MetricValueRow(
            valueText = formatNumber(eth, 0),
            unit = "%",
            valueColor = if (eth == null) palette.muted else palette.green,
            fontSizeSp = 24f,
            palette = palette,
            ui = ui,
        )
        SplitFuelBar(
            ethanolFraction = ((eth ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f),
            hasValue = eth != null,
            palette = palette,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(8f)),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScaleLabel("ETANOL ${eth?.roundToInt()?.toString() ?: "—"}%", palette.green, ui)
            ScaleLabel("GAS ${gas?.roundToInt()?.toString() ?: "—"}%", palette.blue, ui)
        }
    }
}

@Composable
internal fun BarometricAtmCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val atm = state.barometricAtm
    val kpa = state.values[Signal.Barometric]
    val alt = state.barometricAltitude
    val subtitle = if (kpa != null && alt != null) {
        "~${alt} m alt. · ${kpa.roundToInt()} kPa"
    } else {
        "kPa ÷ 101,325"
    }

    HudCard(palette, ui, modifier) {
        CardHeader("BAROMÉTRICA", state.pidLabel(Signal.Barometric), palette, ui)
        MetricValueRow(
            valueText = formatNumber(atm, 3),
            unit = "atm",
            valueColor = if (atm == null) palette.muted else palette.ink,
            fontSizeSp = 23f,
            palette = palette,
            ui = ui,
        )
        HudText(
            text = subtitle,
            color = palette.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = tabularTextStyle(),
        )
    }
}

// ============================================================================
// 10 · Screen 3: SENSORES (Grade 4×4 de sensores)
// ============================================================================

private data class SensorTileSpec(
    val pidLabel: String,
    val title: String,
    val valueText: String,
    val unit: String,
    val color: Color,
)

@Composable
internal fun SensoresScreen(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
) {
    val v = state.values
    val rpm = v[Signal.RPM]
    val coolant = v[Signal.Coolant]
    val intake = v[Signal.Intake]
    val o2Pre = v[Signal.O2PreCat]
    val o2Post = v[Signal.O2PostCat]
    val lambdaTarget = v[Signal.LambdaTarget]
    val stft = v[Signal.Stft]
    val ltft = v[Signal.Trim]
    val moduleV = v[Signal.ModuleVoltage]
    val fuelLvl = v[Signal.FuelLevel]
    val ethanol = v[Signal.Ethanol]
    val atm = state.barometricAtm

    val combinedTrims = if (stft == null && ltft == null) {
        "—"
    } else {
        "${formatNumber(stft, 1, signed = true)}/${formatNumber(ltft, 1, signed = true)}"
    }
    val combinedTrimColor = when {
        stft == null && ltft == null -> palette.muted
        (stft != null && kotlin.math.abs(stft) > 8.0) || (ltft != null && kotlin.math.abs(ltft) > 8.0) -> palette.red
        else -> palette.green
    }

    val tiles = listOf(
        SensorTileSpec(
            state.pidLabel(Signal.RPM),
            "ROTAÇÃO",
            rpm?.let { String.format(Portuguese, "%,d", it.roundToInt()) } ?: "—",
            "RPM",
            when {
                rpm == null -> palette.muted
                rpm >= state.shiftLightRpm -> palette.red
                else -> palette.green
            },
        ),
        SensorTileSpec(state.pidLabel(Signal.Speed), "VELOCIDADE", formatNumber(v[Signal.Speed], 0), "km/h", valueOrMuted(v[Signal.Speed], palette.ink, palette)),
        SensorTileSpec(state.pidLabel(Signal.Load), "CARGA", formatNumber(v[Signal.Load], 0), "%", valueOrMuted(v[Signal.Load], palette.ink, palette)),
        SensorTileSpec(state.pidLabel(Signal.TPS), "TPS", formatNumber(v[Signal.TPS], 1), "%", valueOrMuted(v[Signal.TPS], palette.ink, palette)),
        SensorTileSpec(state.pidLabel(Signal.Advance), "AVANÇO", formatNumber(v[Signal.Advance], 1, signed = true), "°", valueOrMuted(v[Signal.Advance], palette.ink, palette)),
        SensorTileSpec(state.pidLabel(Signal.MAP), "COLETOR MAP", formatNumber(v[Signal.MAP], 0), "kPa", valueOrMuted(v[Signal.MAP], palette.ink, palette)),
        SensorTileSpec(
            state.pidLabel(Signal.Intake),
            "ADMISSÃO",
            formatNumber(intake, 0),
            "°C",
            when {
                intake == null -> palette.muted
                intake < 10.0 -> palette.blue
                intake > 58.0 -> palette.red
                else -> palette.green
            },
        ),
        SensorTileSpec(state.pidLabel(Signal.Barometric), "BAROMÉTRICA", formatNumber(atm, 3), "atm", valueOrMuted(atm, palette.ink, palette)),
        SensorTileSpec(state.pidLabel(Signal.O2PreCat), "O2 PRÉ B1S1", formatNumber(o2Pre, 2), "V", o2SemanticColor(o2Pre, palette)),
        SensorTileSpec(state.pidLabel(Signal.O2PostCat), "O2 PÓS B1S2", formatNumber(o2Post, 2), "V", o2SemanticColor(o2Post, palette)),
        SensorTileSpec(
            state.pidLabel(Signal.LambdaTarget),
            "LAMBDA ALVO",
            formatNumber(lambdaTarget, 2),
            "λ",
            when {
                lambdaTarget == null -> palette.muted
                lambdaTarget > 1.03 -> palette.blue
                lambdaTarget < 0.97 -> palette.red
                else -> palette.green
            },
        ),
        SensorTileSpec(state.pidLabel(Signal.Stft).removePrefix("0x") + "/" + state.pidLabel(Signal.Trim).removePrefix("0x"), "STFT / LTFT", combinedTrims, "%", combinedTrimColor),
        SensorTileSpec(state.pidLabel(Signal.Coolant), "ARREFEC.", formatNumber(coolant, 0), "°C", coolantSemanticColor(coolant, palette)),
        SensorTileSpec(
            state.pidLabel(Signal.ModuleVoltage),
            "MÓDULO ECU",
            formatNumber(moduleV, 2),
            "V",
            when {
                moduleV == null -> palette.muted
                moduleV < 12.2 -> palette.blue
                moduleV > 14.8 -> palette.red
                else -> palette.green
            },
        ),
        SensorTileSpec(
            state.pidLabel(Signal.FuelLevel),
            "TANQUE",
            formatNumber(fuelLvl, 0),
            "%",
            when {
                fuelLvl == null -> palette.muted
                fuelLvl < 15.0 -> palette.red
                else -> palette.green
            },
        ),
        SensorTileSpec(state.pidLabel(Signal.Ethanol), "ÁLCOOL", formatNumber(ethanol, 0), "%", valueOrMuted(ethanol, palette.green, palette)),
    )

    val gap = ui.dp(6f)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = ui.dp(6f)),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        for (rowIndex in 0 until 4) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                for (colIndex in 0 until 4) {
                    val spec = tiles[rowIndex * 4 + colIndex]
                    SensorGridCell(
                        spec = spec,
                        palette = palette,
                        ui = ui,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .defaultMinSize(minHeight = ui.dp(if (ui.isLandscape) 64f else 56f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun SensorGridCell(
    spec: SensorTileSpec,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(ui.dp(8f))
    Column(
        modifier
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.border, shape)
            .padding(horizontal = ui.dp(7f), vertical = ui.dp(5f)),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(
                text = spec.title,
                color = palette.muted,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(if (ui.isLandscape) 9f else 7.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            HudText(
                text = spec.pidLabel,
                color = palette.muted.copy(alpha = 0.72f),
                fontFamily = FontFamily.Monospace,
                fontSize = ui.sp(if (ui.isLandscape) 8.2f else 7.2f),
                maxLines = 1,
                style = tabularTextStyle(),
            )
        }
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(ui.dp(3f)),
        ) {
            val compactText = spec.valueText.length > 6
            val baseSize = when {
                compactText && !ui.isLandscape -> 12.5f
                compactText -> 15.5f
                !ui.isLandscape -> 16.5f
                else -> 21f
            }
            HudText(
                text = spec.valueText,
                color = spec.color,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Black,
                fontSize = ui.sp(baseSize),
                lineHeight = ui.sp(baseSize + 2f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                style = tabularTextStyle(),
            )
            HudText(
                text = spec.unit,
                color = palette.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = ui.sp(if (ui.isLandscape) 9f else 7.5f),
                modifier = Modifier.padding(bottom = ui.dp(1.5f)),
                maxLines = 1,
            )
        }
    }
}

// ============================================================================
// 08 · Screen 4: CONFIG (Scrollable: Tema, WCAG, Shift Light & Diagnóstico OBD2)
// ============================================================================

@Composable
internal fun ConfigScreen(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onConnect: () -> Unit,
    onExit: () -> Unit,
    onDisconnect: () -> Unit,
    onSimulate: () -> Unit,
    onSelectBackground: (String) -> Boolean,
    onSetStrongBorders: (Boolean) -> Unit,
    onSetVerticalRpmLayout: (Boolean) -> Unit,
    onAdjustShiftRpm: (Int) -> Unit,
    onResetThemeDefaults: () -> Unit,
    onScanPids: () -> Unit,
    onSetPid: (Signal, Int?) -> Unit,
) {
    var hexDraft by remember { mutableStateOf(state.backgroundHex) }
    var hexInvalid by remember { mutableStateOf(false) }
    LaunchedEffect(state.backgroundHex) {
        hexDraft = state.backgroundHex
        hexInvalid = false
    }

    val gap = ui.dp(8f)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = ui.dp(6f)),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (ui.isLandscape) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.Top,
            ) {
                ThemePresetsAndHexPanel(
                    state = state,
                    palette = palette,
                    ui = ui,
                    hexDraft = hexDraft,
                    hexInvalid = hexInvalid,
                    onHexDraftChange = {
                        hexDraft = it
                        hexInvalid = false
                    },
                    onApplyHex = {
                        val ok = onSelectBackground(hexDraft)
                        hexInvalid = !ok
                    },
                    onSelectPreset = { preset ->
                        onSelectBackground(preset.hex)
                    },
                    modifier = Modifier.weight(1.16f),
                )
                PreviewAndControlsPanel(
                    state = state,
                    palette = palette,
                    ui = ui,
                    onConnect = onConnect,
                    onDisconnect = onDisconnect,
                    onSimulate = onSimulate,
                    onSetStrongBorders = onSetStrongBorders,
                    onSetVerticalRpmLayout = onSetVerticalRpmLayout,
                    onAdjustShiftRpm = onAdjustShiftRpm,
                    onResetThemeDefaults = onResetThemeDefaults,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            ThemePresetsAndHexPanel(
                state = state,
                palette = palette,
                ui = ui,
                hexDraft = hexDraft,
                hexInvalid = hexInvalid,
                onHexDraftChange = {
                    hexDraft = it
                    hexInvalid = false
                },
                onApplyHex = {
                    val ok = onSelectBackground(hexDraft)
                    hexInvalid = !ok
                },
                onSelectPreset = { preset ->
                    onSelectBackground(preset.hex)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            PreviewAndControlsPanel(
                state = state,
                palette = palette,
                ui = ui,
                onConnect = onConnect,
                onDisconnect = onDisconnect,
                onSimulate = onSimulate,
                onSetStrongBorders = onSetStrongBorders,
                onSetVerticalRpmLayout = onSetVerticalRpmLayout,
                onAdjustShiftRpm = onAdjustShiftRpm,
                onResetThemeDefaults = onResetThemeDefaults,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        PidSettingsActions(state, palette, ui, onScanPids, onSetPid)

        ObdAdapterDiagnosticsCard(
            state = state,
            palette = palette,
            ui = ui,
            modifier = Modifier.fillMaxWidth(),
        )

        val exitShape = RoundedCornerShape(ui.dp(10f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(exitShape)
                .background(palette.red.copy(alpha = 0.14f))
                .border(1.2.dp, palette.red, exitShape)
                .clickable(onClick = onExit)
                .padding(horizontal = ui.dp(12f), vertical = ui.dp(11f)),
            contentAlignment = Alignment.Center,
        ) {
            HudText(
                text = "ENCERRAR APLICATIVO",
                color = palette.red,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(11f),
                letterSpacing = ui.sp(0.8f),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ConfigCard(
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(ui.dp(10f))
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.border, shape)
            .padding(horizontal = ui.dp(10f), vertical = ui.dp(9f)),
        verticalArrangement = Arrangement.spacedBy(ui.dp(8f)),
        content = content,
    )
}

@Composable
private fun ThemePresetsAndHexPanel(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    hexDraft: String,
    hexInvalid: Boolean,
    onHexDraftChange: (String) -> Unit,
    onApplyHex: () -> Unit,
    onSelectPreset: (ThemePreset) -> Unit,
    modifier: Modifier,
) {
    val presets = ThemePreset.entries
    val gap = ui.dp(6f)

    ConfigCard(palette, ui, modifier) {
        CardHeader("FUNDO & CONTRASTE WCAG", state.backgroundHex, palette, ui)

        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            for (row in 0 until 2) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (col in 0 until 3) {
                        val preset = presets[row * 3 + col]
                        val selected = state.backgroundHex.equals(preset.hex, ignoreCase = true)
                        val swatchColor = parseHexColor(preset.hex)
                        val shape = RoundedCornerShape(ui.dp(7f))
                        Row(
                            Modifier
                                .weight(1f)
                                .clip(shape)
                                .background(palette.cardAlt)
                                .border(
                                    width = if (selected) 1.6.dp else 1.dp,
                                    color = if (selected) palette.green else palette.border,
                                    shape = shape,
                                )
                                .clickable { onSelectPreset(preset) }
                                .padding(horizontal = ui.dp(6f), vertical = ui.dp(7f)),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(ui.dp(6f)),
                        ) {
                            Box(
                                Modifier
                                    .size(ui.dp(15f))
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(1.dp, palette.muted.copy(alpha = 0.45f), CircleShape),
                            )
                            Column(Modifier.weight(1f)) {
                                HudText(
                                    text = preset.label,
                                    color = palette.ink,
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = ui.sp(9.2f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                HudText(
                                    text = preset.hex,
                                    color = palette.muted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = ui.sp(8f),
                                    maxLines = 1,
                                    style = tabularTextStyle(),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Custom HEX input + WCAG badge
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ui.dp(6f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val inputShape = RoundedCornerShape(ui.dp(6f))
            BasicTextField(
                value = hexDraft,
                onValueChange = { next ->
                    if (next.length <= 7) onHexDraftChange(next)
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = palette.ink,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = ui.sp(11f),
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(palette.green),
                modifier = Modifier
                    .width(ui.dp(92f))
                    .clip(inputShape)
                    .background(palette.cardAlt)
                    .border(
                        1.dp,
                        if (hexInvalid) palette.red else palette.border,
                        inputShape,
                    )
                    .padding(horizontal = ui.dp(8f), vertical = ui.dp(5f)),
            )

            ActionChip("APLICAR", palette.green, palette, ui, onClick = onApplyHex)

            val ratio = String.format(Locale.US, "%.1f:1", palette.inkContrastRatio)
            val wcagGrade = if (palette.inkContrastRatio >= 7.0) "AAA" else "AA"
            val modeName = if (palette.isDayPalette) "DIA" else "ESCURO"
            HudText(
                text = "WCAG $wcagGrade · $ratio · $modeName",
                color = palette.green,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(8.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.End,
                style = tabularTextStyle(),
            )
        }
    }
}

@Composable
private fun PreviewAndControlsPanel(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onSimulate: () -> Unit,
    onSetStrongBorders: (Boolean) -> Unit,
    onSetVerticalRpmLayout: (Boolean) -> Unit,
    onAdjustShiftRpm: (Int) -> Unit,
    onResetThemeDefaults: () -> Unit,
    modifier: Modifier,
) {
    ConfigCard(palette, ui, modifier) {
        // Mini Live Preview
        val previewShape = RoundedCornerShape(ui.dp(8f))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(previewShape)
                .background(palette.background)
                .border(1.2.dp, palette.border, previewShape)
                .padding(horizontal = ui.dp(9f), vertical = ui.dp(6f)),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                HudText(
                    text = "MINI PREVIEW AO VIVO",
                    color = palette.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = ui.sp(8f),
                    maxLines = 1,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ui.dp(8f)),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    HudText(
                        text = "${formatNumber(state.values[Signal.Speed] ?: 84.0, 0)} km/h",
                        color = palette.ink,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Black,
                        fontSize = ui.sp(15f),
                        maxLines = 1,
                        style = tabularTextStyle(),
                    )
                    HudText(
                        text = "${formatNumber(state.values[Signal.Coolant] ?: 90.0, 0)} °C",
                        color = palette.green,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = ui.sp(13f),
                        maxLines = 1,
                        style = tabularTextStyle(),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(ui.dp(4f))) {
                SemanticDot(palette.blue, ui)
                SemanticDot(palette.green, ui)
                SemanticDot(palette.ink, ui)
                SemanticDot(palette.red, ui)
            }
        }

        // Shift Light Stepper
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(
                text = "SHIFT LIGHT",
                color = palette.muted,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(9.5f),
                maxLines = 1,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(ui.dp(6f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip("−100", palette.ink, palette, ui) {
                    onAdjustShiftRpm(-AppPreferences.SHIFT_RPM_STEP)
                }
                HudText(
                    text = String.format(Portuguese, "%,d RPM", state.shiftLightRpm),
                    color = if (palette.isDayPalette) Color(0xFFB45309) else palette.shiftYellow,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = ui.sp(12f),
                    maxLines = 1,
                    style = tabularTextStyle(),
                )
                ActionChip("+100", palette.ink, palette, ui) {
                    onAdjustShiftRpm(AppPreferences.SHIFT_RPM_STEP)
                }
            }
        }

        // Borders Toggle (SUAVE / FORTE)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(
                text = "BORDAS DOS CARDS",
                color = palette.muted,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(9.5f),
                maxLines = 1,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(ui.dp(5f))) {
                ActionChip(
                    label = "SUAVE",
                    accent = if (!state.strongBorders) palette.green else palette.muted,
                    palette = palette,
                    ui = ui,
                    selected = !state.strongBorders,
                    onClick = { onSetStrongBorders(false) },
                )
                ActionChip(
                    label = "FORTE",
                    accent = if (state.strongBorders) palette.green else palette.muted,
                    palette = palette,
                    ui = ui,
                    selected = state.strongBorders,
                    onClick = { onSetStrongBorders(true) },
                )
            }
        }

        // RPM Layout Toggle (HORIZONTAL / VERTICAL)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(
                text = "RPM",
                color = palette.muted,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(9.5f),
                maxLines = 1,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(ui.dp(5f))) {
                ActionChip(
                    label = "HORIZONTAL",
                    accent = if (!state.verticalRpmLayout) palette.green else palette.muted,
                    palette = palette,
                    ui = ui,
                    selected = !state.verticalRpmLayout,
                    onClick = { onSetVerticalRpmLayout(false) },
                )
                ActionChip(
                    label = "VERTICAL",
                    accent = if (state.verticalRpmLayout) palette.green else palette.muted,
                    palette = palette,
                    ui = ui,
                    selected = state.verticalRpmLayout,
                    onClick = { onSetVerticalRpmLayout(true) },
                )
            }
        }

        // Footer: Restore Default + Bluetooth/Simulation controls
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionChip("RESTAURAR PADRÃO", palette.muted, palette, ui, onClick = onResetThemeDefaults)

            Row(horizontalArrangement = Arrangement.spacedBy(ui.dp(5f))) {
                when (state.mode) {
                    HudState.Mode.Connected, HudState.Mode.Connecting -> {
                        ActionChip("DESCONECTAR", palette.red, palette, ui, onClick = onDisconnect)
                    }
                    HudState.Mode.Simulation -> {
                        ActionChip("BLUETOOTH", palette.green, palette, ui, onClick = onConnect)
                    }
                    HudState.Mode.Disconnected, HudState.Mode.Splash -> {
                        ActionChip("SIMULAR", palette.muted, palette, ui, onClick = onSimulate)
                        ActionChip("BLUETOOTH", palette.green, palette, ui, onClick = onConnect)
                    }
                }
            }
        }
    }
}

@Composable
private fun ObdAdapterDiagnosticsCard(
    state: HudState,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val modeBadge = when (state.mode) {
        HudState.Mode.Connected -> "CONECTADO AO VIVO"
        HudState.Mode.Connecting -> "CONECTANDO..."
        HudState.Mode.Simulation -> "MODO SIMULAÇÃO"
        HudState.Mode.Disconnected, HudState.Mode.Splash -> "DESCONECTADO"
    }
    val pidsSummary = if (state.supportedPidCount > 0 || state.activePidCount > 0) {
        "${state.supportedPidCount} carro · ${state.activePidCount} painel"
    } else {
        "—"
    }
    val peakCeiling = state.adapterPeakCeilingHz
    val sustainedCeiling = state.adapterSustainedCeilingHz
    val actualHz = state.actualRateHz
    val targetHz = state.targetRateHz

    val scaleMaxHz = maxOf(
        targetHz,
        peakCeiling ?: 0.0,
        actualHz ?: 0.0,
        10.0,
    )

    ConfigCard(palette, ui, modifier) {
        CardHeader("ADAPTADOR OBD2 · DESEMPENHO & LIMITES DA ECU", modeBadge, palette, ui)

        // Row 1 & Row 2: Hardware / ECU Metadata (3 columns x 2 rows)
        val metaGap = ui.dp(6f)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(metaGap),
        ) {
            DiagnosticMetaCell(
                label = "DISPOSITIVO",
                value = state.deviceName ?: "Nenhum salvo",
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
            )
            DiagnosticMetaCell(
                label = "MAC SALVO",
                value = state.deviceAddress ?: "—",
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
            )
            DiagnosticMetaCell(
                label = "VERSÃO ELM327 (ATI)",
                value = state.adapterVersion ?: "—",
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1.1f),
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(metaGap),
        ) {
            DiagnosticMetaCell(
                label = "PROTOCOLO (ATDPN)",
                value = elmProtocolDescription(state.protocol),
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1.25f),
            )
            DiagnosticMetaCell(
                label = "ECU ATIVA",
                value = state.ecu ?: "—",
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(0.75f),
            )
            DiagnosticMetaCell(
                label = "PIDS (SUPORTADOS / ATIVOS)",
                value = pidsSummary,
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1.1f),
            )
        }

        // Real-Time Speed & Latency Strip
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(metaGap),
        ) {
            DiagnosticKpiTile(
                label = "TAXA REAL (2,5 S)",
                value = formatNumber(actualHz, 1),
                unit = "leit/s (Hz)",
                color = if (actualHz != null) palette.green else palette.muted,
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
            )
            DiagnosticKpiTile(
                label = "LATÊNCIA MÉDIA",
                value = formatNumber(state.avgLatencyMs, 1),
                unit = "ms/PID",
                color = if (state.avgLatencyMs != null) palette.ink else palette.muted,
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
            )
            val minText = state.minLatencyMs?.toString() ?: "—"
            val lastSuffix = state.lastLatencyMs?.let { "ms (últ. ${it}ms)" } ?: "ms"
            DiagnosticKpiTile(
                label = "LATÊNCIA MÍNIMA",
                value = minText,
                unit = lastSuffix,
                color = if (state.minLatencyMs != null) palette.blue else palette.muted,
                palette = palette,
                ui = ui,
                modifier = Modifier.weight(1f),
            )
        }

        // Comparative Bus Limits Bars
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ui.dp(8f)))
                .background(palette.cardAlt)
                .border(1.dp, palette.border, RoundedCornerShape(ui.dp(8f)))
                .padding(horizontal = ui.dp(9f), vertical = ui.dp(7f)),
            verticalArrangement = Arrangement.spacedBy(ui.dp(6f)),
        ) {
            HudText(
                text = "LIMITES DO BARRAMENTO · TAXA REAL VS. TETO DO ADAPTADOR VS. ALVO DO PAINEL",
                color = palette.muted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(8.3f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            RateComparisonRow(
                label = "Taxa real atual",
                valueLabel = actualHz?.let { "${formatNumber(it, 1)} Hz" } ?: "— Hz",
                fraction = ((actualHz ?: 0.0) / scaleMaxHz).coerceIn(0.0, 1.0),
                barColor = palette.green,
                palette = palette,
                ui = ui,
            )

            val ceilingDetail = when {
                peakCeiling != null && sustainedCeiling != null ->
                    "${formatNumber(peakCeiling, 1)} Hz pico · ${formatNumber(sustainedCeiling, 1)} Hz méd."
                peakCeiling != null -> "${formatNumber(peakCeiling, 1)} Hz"
                else -> "— Hz"
            }
            RateComparisonRow(
                label = "Teto est. adaptador (1000 / mín.)",
                valueLabel = ceilingDetail,
                fraction = ((peakCeiling ?: 0.0) / scaleMaxHz).coerceIn(0.0, 1.0),
                barColor = palette.blue,
                palette = palette,
                ui = ui,
            )

            val busSaturated = peakCeiling != null && targetHz > peakCeiling
            RateComparisonRow(
                label = "Taxa alvo somada (${state.activePidCount} PIDs)",
                valueLabel = if (targetHz > 0.0) "${formatNumber(targetHz, 1)} Hz" else "— Hz",
                fraction = (targetHz / scaleMaxHz).coerceIn(0.0, 1.0),
                barColor = if (busSaturated) palette.red else palette.ink,
                palette = palette,
                ui = ui,
            )

            val noteText = when {
                state.mode == HudState.Mode.Connected && busSaturated ->
                    "Gargalo serial ELM327: o painel pede ${formatNumber(targetHz, 1)} Hz, mas o par adaptador+ECU entrega até ${formatNumber(peakCeiling, 1)} Hz (${state.minLatencyMs} ms mín.)."
                state.mode == HudState.Mode.Connected && peakCeiling != null ->
                    "Folga de barramento OK: demanda de ${formatNumber(targetHz, 1)} Hz abaixo do teto estimado de ${formatNumber(peakCeiling, 1)} Hz."
                state.mode == HudState.Mode.Simulation ->
                    "Simulação ativa (alvo ${formatNumber(targetHz, 1)} Hz para ${state.activePidCount} sinais). Conecte via Bluetooth para medir latência real e versão ATI do ELM327."
                else ->
                    "Conecte o adaptador Bluetooth OBD2 com a ignição ligada para medir taxa real (Hz), latência por PID e teto físico da ECU."
            }
            HudText(
                text = noteText,
                color = if (busSaturated) palette.red else palette.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = ui.sp(8.3f),
                lineHeight = ui.sp(11.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = tabularTextStyle(),
            )
        }
    }
}

@Composable
private fun DiagnosticMetaCell(
    label: String,
    value: String,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(ui.dp(7f))
    Column(
        modifier
            .clip(shape)
            .background(palette.cardAlt)
            .border(1.dp, palette.border, shape)
            .padding(horizontal = ui.dp(8f), vertical = ui.dp(5f)),
        verticalArrangement = Arrangement.spacedBy(ui.dp(2f)),
    ) {
        HudText(
            text = label,
            color = palette.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(7.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        HudText(
            text = value,
            color = palette.ink,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(9.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = tabularTextStyle(),
        )
    }
}

@Composable
private fun DiagnosticKpiTile(
    label: String,
    value: String,
    unit: String,
    color: Color,
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(ui.dp(7f))
    Column(
        modifier
            .clip(shape)
            .background(palette.cardAlt)
            .border(1.dp, palette.border, shape)
            .padding(horizontal = ui.dp(8f), vertical = ui.dp(6f)),
        verticalArrangement = Arrangement.spacedBy(ui.dp(3f)),
    ) {
        HudText(
            text = label,
            color = palette.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        MetricValueRow(
            valueText = value,
            unit = unit,
            valueColor = color,
            fontSizeSp = 19f,
            palette = palette,
            ui = ui,
        )
    }
}

@Composable
private fun RateComparisonRow(
    label: String,
    valueLabel: String,
    fraction: Double,
    barColor: Color,
    palette: HudPalette,
    ui: UiScale,
) {
    Column(verticalArrangement = Arrangement.spacedBy(ui.dp(2.5f))) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudText(
                text = label,
                color = palette.ink,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = ui.sp(9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            HudText(
                text = valueLabel,
                color = barColor,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = ui.sp(9f),
                maxLines = 1,
                style = tabularTextStyle(),
            )
        }
        SegmentedBar(
            fraction = fraction,
            segments = 24,
            activeColor = barColor,
            trackColor = palette.track,
            modifier = Modifier
                .fillMaxWidth()
                .height(ui.dp(6.5f)),
        )
    }
}

@Composable
private fun SemanticDot(color: Color, ui: UiScale) {
    Box(
        Modifier
            .size(ui.dp(9f))
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
internal fun ActionChip(
    label: String,
    accent: Color,
    palette: HudPalette,
    ui: UiScale,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(ui.dp(6f))
    Box(
        Modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.16f) else palette.cardAlt)
            .border(1.dp, if (selected) accent else palette.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = ui.dp(8f), vertical = ui.dp(4.5f)),
    ) {
        HudText(
            text = label,
            color = if (selected) accent else palette.ink,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(9f),
            maxLines = 1,
        )
    }
}

// ============================================================================
// 06 · Full-Screen Shift Light Overlay (5.800 RPM Default)
// ============================================================================

@Composable
private fun ShiftLightWhenActive(state: HudState) {
    val expiresAt = state.shiftLightExpiresAtMs ?: return
    if (!state.isShiftActive(SystemClock.elapsedRealtime())) return
    var fresh by remember(expiresAt) { mutableStateOf(true) }
    LaunchedEffect(expiresAt) {
        delay((expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        fresh = false
    }
    if (fresh) ShiftLightOverlay(state)
}

@Composable
private fun ShiftLightOverlay(state: HudState) {
    val transition = rememberInfiniteTransition(label = "shift_strobe")
    val flash by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 135),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "flash",
    )

    val shiftYellow = Color(0xFFFFD600)
    val shiftInk = Color(0xFF101617)
    val bgColor = lerp(shiftYellow, Color(0xFFFFEA75), flash)
    val borderFlashAlpha = (0.18f + 0.65f * flash).coerceIn(0f, 1f)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(bgColor)
            .border(6.dp, shiftInk.copy(alpha = borderFlashAlpha))
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val density = LocalDensity.current
        val isLandscape = maxWidth >= maxHeight
        val factor = if (isLandscape) {
            minOf(maxWidth / 800.dp, maxHeight / 360.dp)
        } else {
            minOf(maxWidth / 380.dp, maxHeight / 720.dp)
        }
        val ui = remember(isLandscape, factor, density) {
            UiScale(isLandscape, factor.coerceIn(0.65f, 1.45f), density)
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(ui.dp(14f)),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Full 100% RPM bar
            SegmentedBar(
                fraction = 1.0,
                segments = 32,
                activeColor = shiftInk,
                trackColor = shiftInk.copy(alpha = 0.2f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ui.dp(16f)),
            )

            // Giant flashing SHIFT title
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HudText(
                    text = "SHIFT",
                    color = shiftInk.copy(alpha = 0.72f + 0.28f * (1f - flash)),
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Black,
                    fontSize = ui.sp(if (isLandscape) 94f else 74f),
                    letterSpacing = ui.sp(6f),
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // Legible high-contrast bottom telemetry strip (RPM, Speed, Coolant)
            val rpmText = state.values[Signal.RPM]?.let {
                String.format(Portuguese, "%,d", it.roundToInt())
            } ?: "—"
            val speedText = formatNumber(state.values[Signal.Speed], 0)
            val coolantText = formatNumber(state.values[Signal.Coolant], 0)

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(ui.dp(10f)))
                    .background(shiftInk)
                    .padding(horizontal = ui.dp(16f), vertical = ui.dp(10f)),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShiftTelemetryItem("ROTAÇÃO", rpmText, "RPM", shiftYellow, ui)
                ShiftTelemetryItem("VELOCIDADE", speedText, "km/h", Color(0xFFF2F7FA), ui)
                ShiftTelemetryItem("ARREFECIMENTO", coolantText, "°C", Color(0xFF22E58B), ui)
            }
        }
    }
}

@Composable
private fun RowScope.ShiftTelemetryItem(
    label: String,
    value: String,
    unit: String,
    valueColor: Color,
    ui: UiScale,
) {
    Column(
        Modifier.weight(1f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HudText(
            text = label,
            color = Color(0xFF9AA8B5),
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(9f),
            maxLines = 1,
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(ui.dp(4f)),
        ) {
            HudText(
                text = value,
                color = valueColor,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Black,
                fontSize = ui.sp(24f),
                maxLines = 1,
                softWrap = false,
                style = tabularTextStyle(),
            )
            HudText(
                text = unit,
                color = Color(0xFF9AA8B5),
                fontFamily = FontFamily.Monospace,
                fontSize = ui.sp(10f),
                modifier = Modifier.padding(bottom = ui.dp(3f)),
                maxLines = 1,
            )
        }
    }
}

// ============================================================================
// Reusable Cards, Gauges & Semantic Color Helpers
// ============================================================================

@Composable
private fun HudCard(
    palette: HudPalette,
    ui: UiScale,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(ui.dp(10f))
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.border, shape)
            .padding(horizontal = ui.dp(10f), vertical = ui.dp(7f)),
        verticalArrangement = Arrangement.SpaceBetween,
        content = content,
    )
}

@Composable
private fun CardHeader(
    title: String,
    tag: String,
    palette: HudPalette,
    ui: UiScale,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudText(
            text = title,
            color = palette.muted,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = ui.sp(9.6f),
            letterSpacing = ui.sp(0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(ui.dp(4f)))
        HudText(
            text = tag,
            color = palette.muted.copy(alpha = 0.72f),
            fontFamily = FontFamily.Monospace,
            fontSize = ui.sp(8.6f),
            maxLines = 1,
            style = tabularTextStyle(),
        )
    }
}

@Composable
private fun MetricValueRow(
    valueText: String,
    unit: String,
    valueColor: Color,
    fontSizeSp: Float,
    palette: HudPalette,
    ui: UiScale,
    unitSizeSp: Float = 10.5f,
) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(ui.dp(4f)),
    ) {
        HudText(
            text = valueText,
            color = valueColor,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Black,
            fontSize = ui.sp(fontSizeSp),
            lineHeight = ui.sp(fontSizeSp + 2f),
            maxLines = 1,
            softWrap = false,
            style = tabularTextStyle(),
        )
        if (unit.isNotEmpty()) {
            HudText(
                text = unit,
                color = palette.muted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = ui.sp(unitSizeSp),
                modifier = Modifier.padding(bottom = ui.dp(2.5f)),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SegmentedBar(
    fraction: Double,
    segments: Int,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val gap = 2.dp.toPx()
        val segWidth = (size.width - gap * (segments - 1)) / segments
        if (segWidth <= 0f) return@Canvas
        val corner = CornerRadius(2.dp.toPx())
        val filled = fraction.coerceIn(0.0, 1.0) * segments
        for (i in 0 until segments) {
            val origin = Offset(i * (segWidth + gap), 0f)
            drawRoundRect(trackColor, origin, Size(segWidth, size.height), corner)
            val amount = (filled - i).coerceIn(0.0, 1.0).toFloat()
            if (amount > 0f) {
                drawRoundRect(activeColor, origin, Size(segWidth * amount, size.height), corner)
            }
        }
    }
}

@Composable
private fun WedgeBar(
    fraction: Double,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val segments = 18
        val gap = 2.dp.toPx()
        val segWidth = (size.width - gap * (segments - 1)) / segments
        if (segWidth <= 0f) return@Canvas
        val corner = CornerRadius(1.5.dp.toPx())
        val filled = fraction.coerceIn(0.0, 1.0) * segments
        for (i in 0 until segments) {
            val heightRatio = 0.26f + 0.74f * (i.toFloat() / (segments - 1))
            val segHeight = size.height * heightRatio
            val origin = Offset(i * (segWidth + gap), size.height - segHeight)
            drawRoundRect(trackColor, origin, Size(segWidth, segHeight), corner)
            val amount = (filled - i).coerceIn(0.0, 1.0).toFloat()
            if (amount > 0f) {
                drawRoundRect(activeColor, origin, Size(segWidth * amount, segHeight), corner)
            }
        }
    }
}

@Composable
private fun ZeroCenteredTrimBar(
    trimPct: Double?,
    palette: HudPalette,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val corner = CornerRadius(3.dp.toPx())
        drawRoundRect(palette.track, Offset.Zero, size, corner)

        val centerX = size.width / 2f
        if (trimPct != null) {
            val norm = (trimPct / 25.0).toFloat().coerceIn(-1f, 1f)
            val fillColor = trimSemanticColor(trimPct, palette)
            if (norm < 0f) {
                val w = centerX * (-norm)
                drawRoundRect(fillColor, Offset(centerX - w, 0f), Size(w, size.height), corner)
            } else if (norm > 0f) {
                val w = centerX * norm
                drawRoundRect(fillColor, Offset(centerX, 0f), Size(w, size.height), corner)
            }
        }

        // Center zero tick
        drawLine(
            color = palette.green,
            start = Offset(centerX, -1.dp.toPx()),
            end = Offset(centerX, size.height + 1.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
        )
    }
}

@Composable
private fun ThreeZoneMixtureBar(
    markerFraction: Float?,
    palette: HudPalette,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val gap = 2.dp.toPx()
        val zoneWidth = (size.width - gap * 2f) / 3f
        if (zoneWidth <= 0f) return@Canvas
        val corner = CornerRadius(2.dp.toPx())
        val alpha = if (markerFraction != null) 0.42f else 0.22f

        drawRoundRect(palette.blue.copy(alpha = alpha), Offset(0f, 0f), Size(zoneWidth, size.height), corner)
        drawRoundRect(palette.green.copy(alpha = alpha), Offset(zoneWidth + gap, 0f), Size(zoneWidth, size.height), corner)
        drawRoundRect(palette.red.copy(alpha = alpha), Offset((zoneWidth + gap) * 2f, 0f), Size(zoneWidth, size.height), corner)

        if (markerFraction != null) {
            val x = (markerFraction.coerceIn(0f, 1f) * size.width).coerceIn(2.dp.toPx(), size.width - 2.dp.toPx())
            drawRoundRect(
                color = palette.ink,
                topLeft = Offset(x - 2.dp.toPx(), -1.5.dp.toPx()),
                size = Size(4.dp.toPx(), size.height + 3.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun SplitFuelBar(
    ethanolFraction: Float,
    hasValue: Boolean,
    palette: HudPalette,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val corner = CornerRadius(3.dp.toPx())
        if (!hasValue) {
            drawRoundRect(palette.track, Offset.Zero, size, corner)
            return@Canvas
        }
        val gap = 2.dp.toPx()
        val ethWidth = ((size.width - gap) * ethanolFraction).coerceIn(0f, size.width)
        val gasWidth = (size.width - gap - ethWidth).coerceAtLeast(0f)
        if (ethWidth > 0f) {
            drawRoundRect(palette.green, Offset.Zero, Size(ethWidth, size.height), corner)
        }
        if (gasWidth > 0f) {
            val startX = if (ethWidth > 0f) ethWidth + gap else 0f
            drawRoundRect(palette.blue, Offset(startX, 0f), Size(gasWidth, size.height), corner)
        }
    }
}

@Composable
internal fun tabularTextStyle(): TextStyle =
    LocalTextStyle.current.copy(fontFeatureSettings = "tnum")

private fun valueOrMuted(value: Double?, active: Color, palette: HudPalette): Color =
    if (value == null) palette.muted else active

private fun coolantSemanticColor(coolant: Double?, palette: HudPalette): Color = when {
    coolant == null -> palette.muted
    coolant < 75.0 -> palette.blue
    coolant > 103.0 -> palette.red
    else -> palette.green
}

private fun o2SemanticColor(volts: Double?, palette: HudPalette): Color = when {
    volts == null -> palette.muted
    volts < 0.30 -> palette.blue
    volts > 0.72 -> palette.red
    else -> palette.green
}

private fun trimSemanticColor(trim: Double?, palette: HudPalette): Color = when {
    trim == null -> palette.muted
    trim < -8.0 -> palette.blue
    trim > 8.0 -> palette.red
    else -> palette.green
}

private fun formatNumber(value: Double?, decimals: Int = 1, signed: Boolean = false): String {
    if (value == null || value.isNaN() || value.isInfinite()) return "—"
    val prefix = if (signed) "+" else ""
    return String.format(Portuguese, "%$prefix.${decimals}f", value)
}

/** Card text is always a single line: never wraps; truncates with an ellipsis instead. */
@Composable
internal fun HudText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    @Suppress("UNUSED_PARAMETER") softWrap: Boolean = false,
    @Suppress("UNUSED_PARAMETER") maxLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = if (overflow == TextOverflow.Visible) TextOverflow.Ellipsis else overflow,
        softWrap = false,
        maxLines = 1,
        style = style,
    )
}
