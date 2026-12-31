package app.obd2scan

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.pow

internal enum class ThemePreset(val label: String, val hex: String) {
    Carbon("Carbono", "#0A0D10"),
    OledBlack("Preto OLED", "#000000"),
    Graphite("Grafite", "#14191E"),
    CockpitGreen("Verde Cockpit", "#0D1514"),
    NightBlue("Azul Noturno", "#0A111A"),
    DayMode("Modo Dia", "#E8EEF2");
}

internal data class HudPalette(
    val background: Color,
    val card: Color,
    val cardAlt: Color,
    val border: Color,
    val track: Color,
    val ink: Color,
    val muted: Color,
    val blue: Color,
    val green: Color,
    val red: Color,
    val shiftYellow: Color,
    val shiftInk: Color,
    val liveLed: Color,
    val idleLed: Color,
    val isDayPalette: Boolean,
    val inkContrastRatio: Double,
    val greenContrastRatio: Double,
)

internal fun normalizeHexColor(input: String): String? {
    val clean = input.trim().removePrefix("#").uppercase()
    val expanded = when (clean.length) {
        3 -> buildString(6) {
            for (ch in clean) {
                append(ch)
                append(ch)
            }
        }
        6 -> clean
        else -> return null
    }
    if (!expanded.all { it in '0'..'9' || it in 'A'..'F' }) return null
    return "#$expanded"
}

internal fun parseHexColor(hex: String, fallback: Color = Color(0xFF0A0D10)): Color {
    val normalized = normalizeHexColor(hex) ?: return fallback
    val rgb = normalized.substring(1).toLongOrNull(16) ?: return fallback
    return Color(0xFF000000L or rgb)
}

internal fun relativeLuminance(color: Color): Double {
    fun linear(channel: Float): Double {
        val c = channel.toDouble().coerceIn(0.0, 1.0)
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
}

internal fun contrastRatio(foreground: Color, background: Color): Double {
    val l1 = relativeLuminance(foreground)
    val l2 = relativeLuminance(background)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

internal fun paletteForBackground(backgroundHex: String, strongBorders: Boolean): HudPalette {
    val bg = parseHexColor(backgroundHex)
    val bgLuminance = relativeLuminance(bg)
    // Switch automatically to the WCAG AA High-Contrast Day Palette when background is light
    // or when dark-mode accents would drop below WCAG AA 4.5:1 against the elevated card surface.
    val darkCardCandidate = lerp(bg, Color.White, 0.048f)
    val darkGreen = Color(0xFF22E58B)
    val useDay = bgLuminance > 0.179 || contrastRatio(darkGreen, darkCardCandidate) < 4.5

    return if (useDay) {
        val card = if (bgLuminance > 0.93) Color(0xFFF3F6F9) else Color(0xFFFFFFFF)
        val cardAlt = lerp(bg, card, 0.55f)
        val ink = Color(0xFF0E1419)
        val green = Color(0xFF047857)
        HudPalette(
            background = bg,
            card = card,
            cardAlt = cardAlt,
            border = ink.copy(alpha = if (strongBorders) 0.28f else 0.12f),
            track = Color(0xFFD2DCE5),
            ink = ink,
            muted = Color(0xFF475569),
            blue = Color(0xFF0369A1),
            green = green,
            red = Color(0xFFC81E1E),
            shiftYellow = Color(0xFFFFD600),
            shiftInk = Color(0xFF101617),
            liveLed = Color(0xFF00E600),
            idleLed = Color(0xFF6B7785),
            isDayPalette = true,
            inkContrastRatio = contrastRatio(ink, card),
            greenContrastRatio = contrastRatio(green, card),
        )
    } else {
        val card = darkCardCandidate
        val cardAlt = lerp(bg, Color.White, 0.08f)
        val ink = Color(0xFFF2F7FA)
        HudPalette(
            background = bg,
            card = card,
            cardAlt = cardAlt,
            border = Color.White.copy(alpha = if (strongBorders) 0.24f else 0.09f),
            track = lerp(bg, Color.White, 0.12f),
            ink = ink,
            muted = Color(0xFF8C9AA6),
            blue = Color(0xFF38BDF8),
            green = darkGreen,
            red = Color(0xFFFF4D42),
            shiftYellow = Color(0xFFFFD600),
            shiftInk = Color(0xFF101617),
            liveLed = Color(0xFF00E600),
            idleLed = Color(0xFF6B7785),
            isDayPalette = false,
            inkContrastRatio = contrastRatio(ink, card),
            greenContrastRatio = contrastRatio(darkGreen, card),
        )
    }
}

internal class AppPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var backgroundHex: String
        get() = normalizeHexColor(prefs.getString(KEY_BG_HEX, ThemePreset.Carbon.hex).orEmpty())
            ?: ThemePreset.Carbon.hex
        set(value) {
            val clean = normalizeHexColor(value) ?: return
            prefs.edit().putString(KEY_BG_HEX, clean).apply()
        }

    var strongBorders: Boolean
        get() = prefs.getBoolean(KEY_STRONG_BORDERS, false)
        set(value) = prefs.edit().putBoolean(KEY_STRONG_BORDERS, value).apply()

    var verticalRpmLayout: Boolean
        get() = prefs.getBoolean(KEY_VERTICAL_RPM, false)
        set(value) = prefs.edit().putBoolean(KEY_VERTICAL_RPM, value).apply()

    var shiftLightRpm: Int
        get() = prefs.getInt(KEY_SHIFT_RPM, DEFAULT_SHIFT_LIGHT_RPM).coerceIn(MIN_SHIFT_RPM, MAX_SHIFT_RPM)
        set(value) = prefs.edit().putInt(KEY_SHIFT_RPM, value.coerceIn(MIN_SHIFT_RPM, MAX_SHIFT_RPM)).apply()

    var isRecording: Boolean
        get() = prefs.getBoolean(KEY_RECORDING, true)
        set(value) = prefs.edit().putBoolean(KEY_RECORDING, value).apply()

    fun loadPidOverrides(): Map<Signal, Int> = buildMap {
        for (signal in Signal.entries) {
            val pid = prefs.getInt("pid_${signal.sqlName}", -1)
            if (isDataPid(pid)) put(signal, pid)
        }
    }

    fun savePid(signal: Signal, pid: Int?) {
        val key = "pid_${signal.sqlName}"
        val edit = prefs.edit()
        if (pid == null) edit.remove(key) else edit.putInt(key, pid)
        edit.apply()
    }

    var lastDeviceName: String?
        get() = prefs.getString(KEY_DEVICE_NAME, null)?.takeIf { it.isNotBlank() }
        private set(value) = prefs.edit().putString(KEY_DEVICE_NAME, value).apply()

    var lastDeviceAddress: String?
        get() = prefs.getString(KEY_DEVICE_ADDRESS, null)?.takeIf { it.isNotBlank() }
        private set(value) = prefs.edit().putString(KEY_DEVICE_ADDRESS, value).apply()

    fun saveLastDevice(name: String?, address: String) {
        prefs.edit()
            .putString(KEY_DEVICE_NAME, name)
            .putString(KEY_DEVICE_ADDRESS, address)
            .apply()
    }

    fun resetVisualDefaults() {
        prefs.edit()
            .putString(KEY_BG_HEX, ThemePreset.Carbon.hex)
            .putBoolean(KEY_STRONG_BORDERS, false)
            .putInt(KEY_SHIFT_RPM, DEFAULT_SHIFT_LIGHT_RPM)
            .putBoolean(KEY_VERTICAL_RPM, false)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "app_preferences"
        private const val KEY_BG_HEX = "background_hex"
        private const val KEY_STRONG_BORDERS = "strong_borders"
        private const val KEY_VERTICAL_RPM = "vertical_rpm_layout"
        private const val KEY_SHIFT_RPM = "shift_light_rpm"
        private const val KEY_RECORDING = "recording_enabled"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_DEVICE_ADDRESS = "device_address"
        const val MIN_SHIFT_RPM = 3500
        const val MAX_SHIFT_RPM = 6800
        const val SHIFT_RPM_STEP = 100
    }
}
