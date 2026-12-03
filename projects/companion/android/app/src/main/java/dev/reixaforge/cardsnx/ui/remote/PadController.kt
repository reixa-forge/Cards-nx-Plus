package dev.reixaforge.cardsnx.ui.remote

import dev.reixaforge.cardsnx.connection.Clock
import dev.reixaforge.cardsnx.connection.SystemClock
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.PadButton
import dev.reixaforge.cardsnx.protocol.PadCmd
import dev.reixaforge.cardsnx.protocol.padBits
import dev.reixaforge.cardsnx.protocol.stickValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Stick moves go out at most this often (the page's 70 ms); the last position always follows. */
const val STICK_THROTTLE_MS = 70L

/** While anything is held or a stick is off-centre, the whole pad goes out again this often (the Switch lets go after 10 s of quiet). */
const val PAD_RESEND_MS = 2_500L

/**
 * The controller, as the page drives it: the Switch gets the whole pad (`pad{b,x,y,rx,ry}`) on every
 * change; stick moves are throttled to one per [STICK_THROTTLE_MS] (a stick let go to the centre goes
 * at once); while anything is held or off-centre the pad is sent again every [PAD_RESEND_MS].
 * [releaseAll] lets everything go (the screen calls it when it leaves).
 *
 * Not thread-safe: call it from [scope]'s thread (the main thread on screen).
 */
class PadController(
    private val send: (Command) -> Boolean,
    private val scope: CoroutineScope,
    private val clock: Clock = SystemClock,
) {
    private val held = LinkedHashSet<PadButton>()
    private var x = 0f
    private var y = 0f
    private var rx = 0f
    private var ry = 0f
    private var sentAt = Long.MIN_VALUE / 2
    private var trailing: Job? = null
    private var keepAlive: Job? = null

    private val _pressed = MutableStateFlow<Set<PadButton>>(emptySet())
    /** The buttons held now (for the buttons' lit state). */
    val pressed: StateFlow<Set<PadButton>> = _pressed.asStateFlow()

    private val active: Boolean get() = held.isNotEmpty() || x != 0f || y != 0f || rx != 0f || ry != 0f

    fun press(b: PadButton) {
        if (held.add(b)) changed()
    }

    fun release(b: PadButton) {
        if (held.remove(b)) changed()
    }

    /** A stick at ([x], [y]), each −1..1 with y up positive; NaN or out-of-range values are clamped. */
    fun stick(left: Boolean, x: Float, y: Float) {
        val sx = stickValue(x)
        val sy = stickValue(y)
        if (left) {
            if (sx == this.x && sy == this.y) return
            this.x = sx
            this.y = sy
        } else {
            if (sx == rx && sy == ry) return
            rx = sx
            ry = sy
        }
        val centred = sx == 0f && sy == 0f
        val wait = sentAt + STICK_THROTTLE_MS - clock.now()
        when {
            centred || wait <= 0 -> sendNow()
            trailing?.isActive != true -> trailing = scope.launch {
                delay(wait)
                trailing = null
                sendNow()
            }
            // Otherwise the send already waiting takes the newest position.
        }
    }

    /** Lets every button and both sticks go; sends the empty pad if anything was held. */
    fun releaseAll() {
        trailing?.cancel()
        trailing = null
        keepAlive?.cancel()
        keepAlive = null
        if (!active) return
        held.clear()
        _pressed.value = emptySet()
        x = 0f
        y = 0f
        rx = 0f
        ry = 0f
        sendNow()
    }

    private fun changed() {
        _pressed.value = held.toSet()
        sendNow()
    }

    private fun sendNow() {
        trailing?.cancel()
        trailing = null
        sentAt = clock.now()
        send(PadCmd(padBits(held), x, y, rx, ry))
        if (active && keepAlive?.isActive != true) {
            keepAlive = scope.launch {
                while (active) {
                    val wait = sentAt + PAD_RESEND_MS - clock.now()
                    if (wait > 0) {
                        delay(wait)
                    } else {
                        sendNow()
                    }
                }
                keepAlive = null
            }
        }
    }
}
