package dev.reixaforge.cardsnx.ui.watch

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the picture's delay is made of, as far as the phone can see it (null: not measured yet). */
data class Latency(val networkMs: Int? = null, val decodeMs: Int? = null)

/**
 * Smoothed delays while watching: [roundTrip] for the link (a ping's way there and back, so the
 * picture's one way is about half), [decoded] for the phone's decoder (a frame fed to it until it
 * is drawn). The Switch's own capture and encoding come before both and can't be seen from here.
 * Readings that can't be right (negative, or over [MAX_MS]) are left out.
 */
class LatencyMeter {
    private val lock = Any()
    private var network: Double? = null
    private var decode: Double? = null
    private val _now = MutableStateFlow(Latency())
    val now: StateFlow<Latency> = _now.asStateFlow()

    fun roundTrip(ms: Long) {
        if (ms !in 0..MAX_MS) return
        synchronized(lock) {
            network = smooth(network, ms.toDouble())
            publish()
        }
    }

    fun decoded(us: Long) {
        if (us !in 0..MAX_MS * 1000) return
        synchronized(lock) {
            decode = smooth(decode, us / 1000.0)
            publish()
        }
    }

    fun reset() = synchronized(lock) {
        network = null
        decode = null
        publish()
    }

    private fun smooth(before: Double?, x: Double) = if (before == null) x else before + WEIGHT * (x - before)

    private fun publish() {
        _now.value = Latency(network?.let { Math.round(it).toInt() }, decode?.let { Math.round(it).toInt() })
    }

    companion object {
        const val MAX_MS = 5_000L
        private const val WEIGHT = 0.2
    }
}

/** "Network 6 ms · decode 12 ms", or null before anything is measured. */
fun latencyText(l: Latency): String? {
    val parts = listOfNotNull(l.networkMs?.let { "Network $it ms" }, l.decodeMs?.let { "decode $it ms" })
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.replaceFirstChar { it.uppercase() }
}
