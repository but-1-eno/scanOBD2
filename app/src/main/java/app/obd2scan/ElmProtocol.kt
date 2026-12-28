package app.obd2scan

internal object ElmProtocol {
    private val hex = Regex("[0-9A-F]+")

    fun responses(text: String, pid: Int, protocol: String): Map<String, ByteArray> {
        val header = when (protocol) {
            "6", "8" -> 3
            "7", "9" -> 8
            else -> 6
        }
        val can = protocol in "6".."9"
        val responses = mutableMapOf<String, ByteArray>()
        for (line in text.lineSequence()) {
            val clean = line.filterNot(Char::isWhitespace).uppercase()
            if (clean.length <= header || !hex.matches(clean) || (clean.length - header) % 2 != 0) continue
            val data = clean.substring(header).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val payload = if (can) {
                // The selected Mode 01 HUD PIDs fit in one ISO-TP frame.
                val length = data[0].toInt() and 255
                if (length !in 2..7 || length >= data.size) continue
                data.copyOfRange(1, length + 1)
            } else {
                if (data.size < 3) continue
                data.copyOf(data.size - 1)
            }
            if (payload[0].toInt() == 0x41 && (payload[1].toInt() and 255) == pid) {
                val ecu = if (can) clean.take(header) else clean.substring(4, 6)
                responses[ecu] = payload.copyOfRange(2, payload.size)
            }
        }
        return responses
    }

    fun supported(base: Int, bitmap: ByteArray): Set<Int> {
        if (bitmap.size != 4) return emptySet()
        return (0 until 32).filterTo(mutableSetOf()) { bit ->
            val advertised = bitmap[bit / 8].toInt() and (128 shr (bit % 8))
            advertised != 0 && base + bit + 1 <= 255
        }.mapTo(mutableSetOf()) { base + it + 1 }
    }
}
