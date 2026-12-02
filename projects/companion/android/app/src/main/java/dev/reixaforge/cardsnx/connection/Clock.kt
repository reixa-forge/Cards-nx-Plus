package dev.reixaforge.cardsnx.connection

/** Monotonic milliseconds. Tests pass their virtual time. */
fun interface Clock {
    fun now(): Long
}

/** Wall-clock independent: [System.nanoTime] in milliseconds. */
object SystemClock : Clock {
    override fun now(): Long = System.nanoTime() / 1_000_000
}
