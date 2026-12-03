package dev.reixaforge.cardsnx.pairing

/** Parses what the Switch's pairing QR code (or a pasted key) contains. A link to an address outside the local network is invalid. */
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
        if (!isLan(m.groupValues[1])) return null
        return PairedSwitch(m.groupValues[2].lowercase(), m.groupValues[1])
    }

    /** The Switch is on the local network: 10/8, 172.16/12, 192.168/16, 100.64/10 (Tailscale, CGNAT) or 169.254/16 (link-local). */
    private fun isLan(ip: String): Boolean {
        val (a, b) = ip.split('.').map { it.toInt() }
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127) || (a == 169 && b == 254)
    }
}
