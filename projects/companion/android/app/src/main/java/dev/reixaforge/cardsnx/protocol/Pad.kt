package dev.reixaforge.cardsnx.protocol

import kotlin.math.roundToInt

/** Button bits of the `pad` command's `b` field, as the web page sends them. */
enum class PadButton(val bit: Int) {
    A(0), B(1), X(2), Y(3), L(6), R(7), ZL(8), ZR(9), Plus(10), Minus(11),
    Left(12), Up(13), Right(14), Down(15), Home(18), Capture(19),
}

// (`Set` here is kotlin's: this package has its own `Set` command.)
fun padBits(held: kotlin.collections.Set<PadButton>): Long {
    var bits = 0L
    for (b in held) bits = bits or (1L shl b.bit)
    return bits
}

/** A stick axis clamped to −1..1 and rounded to 2 decimals (NaN reads as 0). */
fun stickValue(v: Float): Float {
    if (v.isNaN()) return 0f
    val clamped = v.coerceIn(-1f, 1f)
    return (clamped * 100f).roundToInt() / 100f
}
