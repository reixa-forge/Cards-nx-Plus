package dev.reixaforge.cardsnx.ui.pairing

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.PairingLink
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.theme.Cards
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads QR codes from camera frames: the luminance (Y) plane through ZXing. Returns the text, or null
 * when the frame holds no readable code. Kept apart from the camera so it stays small.
 */
private class QrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )

    fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.duplicate().apply { rewind() }
        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val rowStride = plane.rowStride
        val height = image.height
        if (rowStride < image.width || bytes.size < rowStride * (height - 1) + image.width) return null
        val source = PlanarYUVLuminanceSource(bytes, rowStride, height, 0, 0, image.width, height, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (e: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}

/**
 * The camera, full screen, looking for the Switch's pairing code. The first frame that holds a valid
 * [PairingLink] goes to [onFound] (once); other codes show a hint. Frames are decoded on a background
 * thread, newest only; the camera is released when this leaves the screen.
 */
@Composable
fun QrScanner(onFound: (PairedSwitch) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val found by rememberUpdatedState(onFound)
    var hint by remember { mutableStateOf("Point it at the QR code on your Switch") }
    val preview = remember { PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // A TextureView, so the rounded frame clips the picture (a SurfaceView would ignore it).
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        } }

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        val done = AtomicBoolean(false)
        val decoder = QrDecoder()
        var provider: ProcessCameraProvider? = null
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image ->
            try {
                if (done.get()) return@setAnalyzer
                val text = decoder.decode(image) ?: return@setAnalyzer
                val s = PairingLink.parse(text)
                if (s != null && done.compareAndSet(false, true)) {
                    main.post { found(s) }
                } else if (s == null) {
                    main.post { hint = "That's not a CardsNX code. Use Pair a phone on your Switch." }
                }
            } catch (e: RuntimeException) {
                // A bad frame: wait for the next one.
            } finally {
                image.close()
            }
        }
        val previewCase = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
        // The activity handles turns itself (no recreation), so the use cases follow the display.
        val displays = context.getSystemService(DisplayManager::class.java)
        val displayId = preview.display?.displayId ?: android.view.Display.DEFAULT_DISPLAY
        fun turn() {
            val rotation = displays?.getDisplay(displayId)?.rotation ?: return
            previewCase.targetRotation = rotation
            analysis.targetRotation = rotation
        }
        turn()
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            override fun onDisplayChanged(id: Int) {
                if (id == displayId) turn()
            }
        }
        displays?.registerDisplayListener(displayListener, main)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val p = future.get()
                    if (!done.get()) {
                        p.unbindAll()
                        p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, previewCase, analysis)
                        provider = p
                    }
                } catch (e: Exception) {
                    hint = "The camera couldn't start. Paste the link instead."
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            displays?.unregisterDisplayListener(displayListener)
            done.set(true)
            provider?.unbind(previewCase, analysis)
            analysis.clearAnalyzer()
            executor.shutdown()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
    ) {
        val frame = RoundedCornerShape(28.dp)
        Box(
            Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(frame)
                .background(Cards.Panel),
        ) {
            AndroidView({ preview }, Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(48.dp)
                    .border(3.dp, Cards.Teal, RoundedCornerShape(22.dp)),
            )
        }
        Text(
            hint,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize),
            color = Cards.Muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 340.dp),
        )
        SoftButton("Cancel", onClick = onCancel, modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth())
    }
}
