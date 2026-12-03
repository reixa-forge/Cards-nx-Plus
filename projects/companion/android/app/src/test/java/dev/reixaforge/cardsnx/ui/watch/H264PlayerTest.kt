package dev.reixaforge.cardsnx.ui.watch

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaCodec

/** The decoder is set up and let go outside the player's lock: nobody waits for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class H264PlayerTest {
    private val keyframe = byteArrayOf(0, 0, 0, 1, 0x65, 0x11)

    @After
    fun tearDown() = ShadowMediaCodec.clearCodecs()

    private fun codec(): MediaCodec {
        ShadowMediaCodec.addDecoder(
            "test.avc",
            ShadowMediaCodec.CodecConfig(1024, 1024) { input, output -> output.put(input) },
        )
        return MediaCodec.createByCodecName("test.avc")
    }

    @Test
    fun release_and_queued_do_not_wait_while_a_decoder_is_being_set_up() {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val failed = AtomicInteger()
        val player = H264Player(
            Surface(SurfaceTexture(0)),
            onOpenFailed = { failed.incrementAndGet() },
            newDecoder = {
                entered.countDown()
                gate.await(10, TimeUnit.SECONDS)
                codec()
            },
        )
        val feeder = Thread { player.feed(keyframe, true) }.apply { start() }
        try {
            assertTrue("open never started", entered.await(5, TimeUnit.SECONDS))

            val done = CountDownLatch(2)
            Thread { player.queued; done.countDown() }.start()
            Thread { player.release(); done.countDown() }.start()
            assertTrue("release or queued waited for the decoder being set up", done.await(2, TimeUnit.SECONDS))
        } finally {
            gate.countDown()
        }
        // The decoder that came after the release is let go, not published; nothing fails.
        feeder.join(5_000)
        assertTrue("feed did not return", !feeder.isAlive)
        assertEquals(0, failed.get())
        assertEquals(0, player.queued)
    }
}
