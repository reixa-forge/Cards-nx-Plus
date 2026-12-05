package dev.reixaforge.cardsnx.ui.pairing

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.reixaforge.cardsnx.R
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.PairingLink
import dev.reixaforge.cardsnx.ui.components.findActivity
import dev.reixaforge.cardsnx.ui.components.AccentButton
import dev.reixaforge.cardsnx.ui.components.Panel
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.launch

object PairingTags {
    const val FIELD = "pairField"
    const val PAIR = "pairButton"
    const val SCAN = "pairScan"
    const val MESSAGE = "pairMessage"
}

const val BAD_PAIRING_TEXT = "That's not a pairing link or key. Use Pair a phone on your Switch."
/** No shared Wi-Fi: the Switch joins the phone's hotspot and the app finds it there. */
const val HOTSPOT_HINT = "No Wi-Fi? Turn on your phone's hotspot and join it from the Switch in System Settings → Internet. " +
    "Docked? Plug your phone into the dock's USB port with its USB mode set to File transfer: it connects by cable."
private const val NO_CAMERA_TEXT = "The camera isn't allowed. Allow it for CardsNX in Settings, then try again."



/** Whether this device has a camera to scan with. */
@Composable
fun rememberCanScan(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
}

/**
 * Pairing: scan the Switch's QR code (asks for the camera first) or paste its link or key.
 * [onPaired] gets the first valid [PairedSwitch]. [onClose] (re-pairing from the app) shows a close button.
 */
@Composable
fun PairingScreen(
    onPaired: (PairedSwitch) -> Unit,
    modifier: Modifier = Modifier,
    canScan: Boolean = rememberCanScan(),
    onClose: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    val coroutines = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    /** The camera was refused for good: only the app's settings page can allow it now. */
    var cameraBlocked by rememberSaveable { mutableStateOf(false) }
    // The box keeps its last text while it closes, so it shrinks instead of snapping empty.
    var shownMessage by remember { mutableStateOf(message) }
    if (message != null) shownMessage = message
    val shake = remember { Animatable(0f) }

    fun done(s: PairedSwitch) {
        haptics.confirm()
        focus.clearFocus()
        onPaired(s)
    }

    fun submit() {
        val s = PairingLink.parse(text)
        if (s == null) {
            message = BAD_PAIRING_TEXT
            haptics.reject()
            coroutines.launch {
                // A short damped wobble of the field, in px.
                shake.snapTo(0f)
                shake.animateTo(0f, spring(dampingRatio = 0.2f, stiffness = 1500f), initialVelocity = 1400f)
            }
        } else {
            message = null
            done(s)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            message = null
            scanning = true
        } else {
            message = NO_CAMERA_TEXT
            // Denied and no rationale to show: Android won't ask again.
            val activity = context.findActivity()
            cameraBlocked = activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
            haptics.reject()
        }
    }

    fun scan() {
        haptics.tick()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            message = null
            cameraBlocked = false
            scanning = true
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    Box(modifier.fillMaxSize().background(Cards.Night)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .safeDrawingPadding()
                .imePadding()
                .padding(horizontal = 18.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painterResource(R.mipmap.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(112.dp),
            )
            Panel(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(top = 8.dp), padding = 22) {
                Text(
                    "Pair your Switch",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Text(
                    buildAnnotatedString {
                        append("On your Switch open ")
                        withStyle(SpanStyle(color = Cards.Ink, fontWeight = FontWeight.SemiBold)) {
                            append("CardsNX → Settings → Internet → Pair a phone")
                        }
                        append(", then scan the code it shows, or paste its link or key here.")
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = MaterialTheme.typography.bodyLarge.lineHeight),
                    color = Cards.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    HOTSPOT_HINT,
                    style = MaterialTheme.typography.bodySmall,
                    color = Cards.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp),
                )
                if (canScan) {
                    AccentButton(
                        "Scan QR code",
                        onClick = ::scan,
                        modifier = Modifier.fillMaxWidth().testTag(PairingTags.SCAN),
                        leading = { Icon(Icons.Rounded.QrCodeScanner, contentDescription = null) },
                    )
                    Text(
                        "or",
                        style = MaterialTheme.typography.bodySmall,
                        color = Cards.Muted,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp),
                    )
                }
                TextField(
                    value = text,
                    onValueChange = {
                        text = it
                        if (message == BAD_PAIRING_TEXT) message = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { translationX = shake.value }
                        .testTag(PairingTags.FIELD),
                    placeholder = { Text("Pairing link or 32-character key", color = Cards.Muted) },
                    singleLine = true,
                    isError = message == BAD_PAIRING_TEXT,
                    shape = Cards.FieldShape,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    trailingIcon = {
                        IconButton(onClick = {
                            clipboard.getText()?.text?.let {
                                text = it.trim()
                                haptics.tick()
                            }
                        }) { Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste", tint = Cards.Muted) }
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Cards.Panel,
                        unfocusedContainerColor = Cards.Panel,
                        errorContainerColor = Cards.Panel,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        errorIndicatorColor = Color.Transparent,
                        cursorColor = Cards.Teal,
                    ),
                )
                SoftButton(
                    "Pair",
                    onClick = ::submit,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag(PairingTags.PAIR),
                )
                AnimatedVisibility(
                    visible = message != null,
                    enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
                ) {
                    val box = RoundedCornerShape(18.dp)
                    Column(
                        Modifier
                            .padding(top = 14.dp)
                            .fillMaxWidth()
                            .clip(box)
                            .background(Cards.Teal.copy(alpha = 0.08f))
                            .border(1.dp, Cards.Teal.copy(alpha = 0.25f), box)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            shownMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Cards.Muted,
                            modifier = Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag(PairingTags.MESSAGE),
                        )
                        if (shownMessage == NO_CAMERA_TEXT && cameraBlocked) {
                            SoftButton(
                                "Open settings",
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                    try {
                                        context.startActivity(intent)
                                    } catch (e: ActivityNotFoundException) {
                                        // No settings app to open: the message still says what to do.
                                    }
                                },
                                modifier = Modifier.padding(top = 10.dp).fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        if (onClose != null) {
            IconButton(onClick = onClose, modifier = Modifier.safeDrawingPadding().padding(8.dp).align(Alignment.TopStart)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Cards.Ink)
            }
        }

        AnimatedVisibility(
            scanning,
            enter = fadeIn(tween(200)) + scaleIn(tween(240), initialScale = 1.04f),
            exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 1.04f),
        ) {
            BackHandler { scanning = false }
            QrScanner(
                onFound = { s ->
                    scanning = false
                    done(s)
                },
                onCancel = { scanning = false },
            )
        }
    }
}
