package dev.reixaforge.cardsnx.pairing

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

enum class ProbeResult { Found, WrongKey, Busy, Nothing }

/**
 * Asks one host whether it is the Switch with [key].
 *
 * Contract for implementations, which [Discovery] relies on:
 * - [probe] must be cancellable, and on cancellation must release its socket at once
 *   ([Discovery] cancels the probes still running as soon as one host answers `Found`).
 * - It must bound its own time and map its own timeouts to [ProbeResult.Nothing]: never let a
 *   `TimeoutCancellationException` escape (use `withTimeoutOrNull`, not `withTimeout`), because
 *   [Discovery] rethrows every `CancellationException` and one escaping timeout would end the scan.
 */
fun interface Prober {
    suspend fun probe(ip: String, key: String): ProbeResult
}

sealed interface DiscoveryResult {
    data class Found(val ip: String) : DiscoveryResult
    data class Busy(val ip: String) : DiscoveryResult
    data class WrongKey(val ip: String) : DiscoveryResult
    object NotFound : DiscoveryResult
}

/**
 * Finds the paired Switch on the local network: last known IP first, then the phone's subnet.
 * [exclude] is never probed (neither as [lastIp] nor in the subnet): pass the IP that was just tried,
 * because the Switch ignores a second attempt from the same phone within its per-IP cooldown.
 */
class Discovery(private val prober: Prober, private val parallelism: Int = 32) {

    suspend fun find(
        key: String,
        lastIp: String?,
        phoneIp: String,
        prefixLength: Int,
        exclude: String? = null,
    ): DiscoveryResult =
        coroutineScope {
            val busy = AtomicReference<String?>(null)
            val wrong = AtomicReference<String?>(null)
            val found = CompletableDeferred<String>()

            suspend fun probe(ip: String): Boolean {
                val r = try {
                    prober.probe(ip, key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ProbeResult.Nothing
                }
                when (r) {
                    ProbeResult.Found -> found.complete(ip)
                    ProbeResult.Busy -> busy.compareAndSet(null, ip)
                    ProbeResult.WrongKey -> wrong.compareAndSet(null, ip)
                    ProbeResult.Nothing -> Unit
                }
                return r == ProbeResult.Found
            }

            val last = lastIp?.takeIf { it != phoneIp && it != exclude }
            if (last != null && probe(last)) return@coroutineScope DiscoveryResult.Found(last)

            val queue = ConcurrentLinkedQueue(subnetHosts(phoneIp, prefixLength).filter { it != last && it != exclude })
            if (queue.isNotEmpty()) {
                val gate = CompletableDeferred<Unit>()
                val workers: List<Job> = List(parallelism.coerceIn(1, queue.size)) {
                    launch {
                        while (!found.isCompleted) {
                            val ip = queue.poll() ?: break
                            if (probe(ip)) break
                        }
                    }
                }
                val watcher = launch {
                    workers.joinAll()
                    gate.complete(Unit)
                }
                found.invokeOnCompletion { gate.complete(Unit) }
                gate.await()
                workers.forEach { it.cancel() }
                watcher.cancel()
            }

            when {
                found.isCompleted -> DiscoveryResult.Found(found.await())
                busy.get() != null -> DiscoveryResult.Busy(busy.get()!!)
                wrong.get() != null -> DiscoveryResult.WrongKey(wrong.get()!!)
                else -> DiscoveryResult.NotFound
            }
        }

    /**
     * Hosts to scan, excluding network, broadcast and the phone itself.
     * Prefix < 24 scans the phone's /24; 24..30 scans exactly that subnet; above 30 scans nothing.
     */
    private fun subnetHosts(phoneIp: String, prefixLength: Int): List<String> {
        if (prefixLength > 30) return emptyList()
        val phone = toInt(phoneIp) ?: return emptyList()
        val prefix = prefixLength.coerceAtLeast(24)
        val mask = (-1 shl (32 - prefix))
        val network = phone and mask
        val broadcast = network or mask.inv()
        val hosts = ArrayList<String>()
        for (a in (network + 1) until broadcast) {
            if (a != phone) hosts += toIp(a)
        }
        return hosts
    }

    private fun toInt(ip: String): Int? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        var v = 0
        for (p in parts) {
            val n = p.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            v = (v shl 8) or n
        }
        return v
    }

    private fun toIp(a: Int): String = "${(a ushr 24) and 255}.${(a ushr 16) and 255}.${(a ushr 8) and 255}.${a and 255}"
}
