package dev.reixaforge.cardsnx.pairing

/** Parses what the Switch's pairing QR code (or a pasted key) contains. */
object PairingLink {
    private const val OCTET = """(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])"""
    private val BARE_KEY = Regex("^[0-9a-f]{32}$", RegexOption.IGNORE_CASE)
    private val LINK = Regex(
        "^http:\\/\\/($OCTET(?:\\.$OCTET){3}):8765\\/?[#?]k=([0-9a-f]{32})(?:&.*)?$",
        RegexOption.IGNORE_CASE,
    )

    fun parse(input: String): PairedSwitch? {
        val text = input.trim()
        if (BARE_KEY.matches(text)) return PairedSwitch(text.lowercase(), null)
        val m = LINK.matchEntire(text) ?: return null
        return PairedSwitch(m.groupValues[2].lowercase(), m.groupValues[1])
    }
}
