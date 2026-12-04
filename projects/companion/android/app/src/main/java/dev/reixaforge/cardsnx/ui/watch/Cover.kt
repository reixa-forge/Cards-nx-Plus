package dev.reixaforge.cardsnx.ui.watch

import kotlin.math.roundToInt

/** The smallest [ratio]-shaped (width / height) size that covers [w] x [h]: what "Fill screen" draws. */
internal fun coverSize(w: Int, h: Int, ratio: Float): Pair<Int, Int> =
    if (h == 0 || w.toFloat() / h >= ratio) {
        w to (w / ratio).roundToInt()
    } else {
        (h * ratio).roundToInt() to h
    }
