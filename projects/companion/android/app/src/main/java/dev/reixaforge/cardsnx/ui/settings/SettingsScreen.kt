package dev.reixaforge.cardsnx.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.reixaforge.cardsnx.BuildConfig
import dev.reixaforge.cardsnx.R
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.ui.components.CardsSlider
import dev.reixaforge.cardsnx.ui.components.GroupBox
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.GroupRowSkeleton
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.Segmented
import dev.reixaforge.cardsnx.ui.theme.ThemePrefs
import dev.reixaforge.cardsnx.ui.theme.AppTheme
import dev.reixaforge.cardsnx.ui.components.cardsSwitchColors
import dev.reixaforge.cardsnx.ui.components.groupShape
import dev.reixaforge.cardsnx.ui.components.pressedOverlay
import dev.reixaforge.cardsnx.ui.components.rememberArriving
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.update.UpdateInstaller
import dev.reixaforge.cardsnx.update.UpdateModel
import dev.reixaforge.cardsnx.update.UpdateUi
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import dev.reixaforge.cardsnx.protocol.Set as SetCmd

/** One of CardsNX's settings the phone can change (the daemon's `kKnobs`), with the page's label. */
sealed interface Knob {
    val key: String
    val label: String
}

/** A whole number from 0 that names one of [options] (the page's select). */
data class ChoiceKnob(override val key: String, override val label: String, val options: List<String>) : Knob {
    val range: IntRange get() = 0..options.lastIndex
}

/** A whole number in [range] (the page's range slider). */
data class RangeKnob(override val key: String, override val label: String, val range: IntRange) : Knob

/** On or off. */
data class ToggleKnob(override val key: String, override val label: String) : Knob

class KnobGroup(val title: String, val knobs: List<Knob>)

/** The page's `KNOBS`, in its groups and order; keys and ranges are the daemon's `kKnobs`. */
val KnobGroups = listOf(
    KnobGroup(
        "Look",
        listOf(
            ChoiceKnob("style", "Style", listOf("Default", "Material 3", "Soft", "Snow", "Signal", "Paper")),
            ChoiceKnob("layout", "Layout", listOf("Default", "Halo")),
            ChoiceKnob("accent", "Highlight colour", listOf("White", "Blue", "Green", "Pink", "Orange", "Purple", "Gold")),
            ChoiceKnob("glass", "Glass", listOf("Clear", "Frosted", "Dark")),
            ChoiceKnob("launchStyle", "Launch animation", listOf("Card jump", "Splash screen", "Card zoom", "Card flip", "Dive in", "Off")),
            RangeKnob("haze", "Background softness", 0..80),
            ToggleKnob("motion", "Animations"),
            ToggleKnob("bgMotion", "Moving background"),
        ),
    ),
    KnobGroup("Status bar", listOf(ToggleKnob("clock24", "24-hour clock"), ToggleKnob("showFree", "Free space"), ToggleKnob("showTemp", "Temperature"))),
    KnobGroup(
        "Sound",
        listOf(
            ToggleKnob("music", "Music"),
            RangeKnob("musicVolume", "Music volume", 0..100),
            ToggleKnob("shuffle", "Shuffle"),
            ToggleKnob("sounds", "Sounds"),
            RangeKnob("soundVolume", "Sound volume", 0..100),
        ),
    ),
    KnobGroup("Notifications", listOf(ToggleKnob("notificationCards", "Notification cards"))),
)

object SettingsTags {
    const val LIST = "settingsList"
    const val UPDATE = "update"
    const val STAY = "stayConnected"
    fun knob(key: String) = "knob-$key"
    fun theme(theme: AppTheme) = "theme-${theme.name}"
}

/** The page's note over the settings. */
const val SETTINGS_NOTE = "These change CardsNX on your Switch straight away (or the next time HOME opens)."

/** A third-party part of the app and its licence (Settings › Licences). */
internal class Licence(val name: String, val what: String, val licence: String)

internal val Licences = listOf(
    Licence("Lexend", "The app's font", "SIL Open Font License 1.1"),
    Licence("Space Grotesk", "Paper's headings", "SIL Open Font License 1.1"),
    Licence("ZXing", "Reads the pairing QR code", "Apache License 2.0"),
    Licence("OkHttp", "Talks to your Switch (and to GitHub when you check for updates)", "Apache License 2.0"),
    Licence("Coil", "Loads game icons and photos", "Apache License 2.0"),
    Licence("AndroidX and Jetpack Compose", "The app's screens", "Apache License 2.0"),
    Licence("Kotlin, kotlinx.coroutines, kotlinx.serialization", "The language and its libraries", "Apache License 2.0"),
)

/**
 * Settings bound to the repository: the last values at once, the Switch's when they come. [updates]
 * drives "Check for updates"; a finished download goes straight to the system installer (after the
 * "Install unknown apps" screen, the first time).
 */
@Composable
fun SettingsRoute(
    repository: SwitchRepository,
    link: SwitchLink,
    onRepair: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    updates: UpdateModel? = null,
    onFiles: (() -> Unit)? = null,
    onToast: (String) -> Unit = {},
) {
    val backup = rememberBackupActions(repository, onToast)
    val linkState by link.state.collectAsStateWithLifecycle()
    val values by repository.settings.collectAsStateWithLifecycle()
    val idle = remember { MutableStateFlow<UpdateUi>(UpdateUi.Idle) }
    val update by (updates?.ui ?: idle).collectAsStateWithLifecycle()
    val install = rememberInstaller { updates?.readyApk() }
    if (updates != null) {
        // Only while Settings is in front: a download that ends meanwhile just shows "Install".
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(updates, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { updates.installs.collect { install(it) } }
        }
    }
    SettingsScreen(
        linkState,
        values,
        onSet = { key, value -> link.send(SetCmd(key, value)) },
        onRepair = onRepair,
        onForget = onForget,
        modifier = modifier,
        contentPadding = contentPadding,
        onFiles = onFiles,
        backup = backup,
        update = update,
        onCheckUpdate = { updates?.check() },
        onUpdate = {
            when (val u = update) {
                is UpdateUi.Available -> updates?.download()
                // The file may have gone with the cache: then the download is offered again.
                is UpdateUi.Ready -> updates?.readyApk()?.let(install)
                else -> Unit
            }
        },
    )
}

/**
 * Installs an APK: the system installer at once when this app may install apps; otherwise the
 * "Install unknown apps" screen first, and the installer when the user comes back allowed. The
 * APK to install then is asked of [ready] (the update's Ready state, which lives outside the
 * activity), so a recreated activity still continues.
 */
@Composable
private fun rememberInstaller(ready: () -> File?): (File) -> Unit {
    val context = LocalContext.current
    val currentReady by rememberUpdatedState(ready)
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val apk = currentReady()
        if (apk != null && apk.exists() && UpdateInstaller.canInstall(context)) UpdateInstaller.install(context, apk)
    }
    return remember<(File) -> Unit>(context, allow) {
        { apk: File ->
            if (UpdateInstaller.canInstall(context)) {
                UpdateInstaller.install(context, apk)
            } else {
                try {
                    allow.launch(UpdateInstaller.permissionIntent(context))
                } catch (e: ActivityNotFoundException) {
                    // No such settings screen: nothing to do.
                }
            }
        }
    }
}

/**
 * Settings: one row per knob (a menu for named choices, a slider for ranges, a switch for on/off)
 * sending `set{key,value}` at once; they can be changed while the Switch is online and its values are
 * known. Then the app's own section: pairing, version, "Check for updates", licences.
 */
@Composable
fun SettingsScreen(
    linkState: LinkState,
    values: Map<String, JsonPrimitive>,
    onSet: (String, JsonPrimitive) -> Boolean,
    onRepair: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** Opens the Files screen (the Switch's SD card); null: no such row. */
    onFiles: (() -> Unit)? = null,
    version: String = BuildConfig.VERSION_NAME,
    update: UpdateUi = UpdateUi.Idle,
    onCheckUpdate: () -> Unit = {},
    onUpdate: () -> Unit = {},
    /** Back up / restore CardsNX's settings and "Stay connected"; null: no such rows. */
    backup: BackupActions? = null,
) {
    val haptics = rememberHaptics()
    val arriving = rememberArriving(linkState)
    val enabled = linkState is LinkState.Online && values.isNotEmpty()
    // What the user set shows at once; the Switch's answer (a new `settings`) replaces it.
    var shown by remember(values) { mutableStateOf(values) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    var licences by rememberSaveable { mutableStateOf(false) }
    val set = { key: String, value: JsonPrimitive ->
        if (onSet(key, value)) {
            shown = shown + (key to value)
            haptics.tick()
        }
    }

    LazyColumn(
        modifier.fillMaxSize().testTag(SettingsTags.LIST),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
    ) {
        item(key = "note") {
            val note = when {
                values.isEmpty() && !arriving -> "Your Switch's settings show up here once it is online."
                !enabled && values.isNotEmpty() -> "$SETTINGS_NOTE They can be changed while your Switch is online."
                else -> SETTINGS_NOTE
            }
            MutedText(note)
        }
        // Nothing known and nothing coming: only the note, no empty groups.
        val groups = if (values.isEmpty() && !arriving) emptyList() else KnobGroups
        for (group in groups) {
            item(key = "title-" + group.title, contentType = "title") { SectionTitle(group.title) }
            if (values.isEmpty()) {
                skeletons(group)
                continue
            }
            group.knobs.forEachIndexed { i, knob ->
                item(key = knob.key, contentType = when (knob) { is ToggleKnob -> "toggle"; is RangeKnob -> "range"; is ChoiceKnob -> "choice" }) {
                    val first = i == 0
                    val last = i == group.knobs.lastIndex
                    val value = shown[knob.key]
                    Box(Modifier.alpha(if (enabled) 1f else 0.55f)) {
                        when (knob) {
                            is ToggleKnob -> ToggleRow(knob, value?.booleanOrNull ?: false, enabled, first, last) { set(knob.key, JsonPrimitive(it)) }
                            is RangeKnob -> RangeRow(knob, value?.intOrNull, enabled, first, last) { set(knob.key, JsonPrimitive(it)) }
                            is ChoiceKnob -> ChoiceRow(knob, value?.intOrNull, enabled, first, last) { set(knob.key, JsonPrimitive(it)) }
                        }
                    }
                }
            }
        }

        if (onFiles != null || backup != null) {
            item(key = "title-sd", contentType = "title") { SectionTitle("Switch") }
            if (onFiles != null) {
                item(key = "files") {
                    ActionRow(Icons.Rounded.Folder, "Files on the SD card", first = true, last = backup == null) {
                        haptics.tick()
                        onFiles()
                    }
                }
            }
            if (backup != null) {
                item(key = "backup") {
                    ActionRow(Icons.Rounded.Backup, "Back up settings to this phone", first = onFiles == null, last = false) {
                        haptics.tick()
                        backup.save()
                    }
                }
                item(key = "restore") {
                    ActionRow(Icons.Rounded.Restore, "Restore settings from a backup", first = false, last = true) {
                        haptics.tick()
                        backup.restore()
                    }
                }
            }
        }
        if (backup != null) {
            item(key = "title-notify", contentType = "title") { SectionTitle("Notifications on this phone") }
            item(key = "stay") {
                StayRow(backup.stayConnected) {
                    haptics.tick()
                    backup.setStayConnected(it)
                }
            }
        }
        // This phone's look: Halo or Paper, kept on the phone.
        item(key = "title-look", contentType = "title") { SectionTitle("App theme") }
        item(key = "theme") {
            val context = LocalContext.current
            Segmented(
                options = AppTheme.entries,
                current = Cards.theme,
                label = { it.label },
                tag = { SettingsTags.theme(it) },
            ) {
                if (it != Cards.theme) {
                    haptics.tick()
                    Cards.theme = it
                    ThemePrefs.save(context, it)
                }
            }
        }
        // The app itself: pairing, version and updates, licences.
        item(key = "title-app", contentType = "title") { SectionTitle("App") }
        item(key = "pair") {
            ActionRow(Icons.Rounded.QrCodeScanner, "Pair another Switch", first = true, last = false) {
                haptics.tick()
                onRepair()
            }
        }
        item(key = "forget") {
            ActionRow(Icons.Rounded.LinkOff, "Forget this Switch", first = false, last = false, tint = Cards.Red) {
                haptics.tick()
                forgetting = true
            }
        }
        item(key = "version") {
            GroupRow(first = false, last = false, dividerStart = 52.dp) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(22.dp))
                Text("Version", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(version, style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
            }
        }
        item(key = "update") {
            UpdateRow(update, onCheck = {
                haptics.tick()
                onCheckUpdate()
            }, onUpdate = {
                haptics.tick()
                onUpdate()
            })
        }
        item(key = "licences") {
            ActionRow(Icons.Rounded.Description, "Licences", first = false, last = true) { licences = true }
        }
    }

    if (forgetting) {
        AlertDialog(
            onDismissRequest = { forgetting = false },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            title = { Text("Forget this Switch?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "This phone stops connecting to it. To connect again, pair it once more (CardsNX → Settings → Internet → Pair a phone on your Switch).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cards.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    forgetting = false
                    onForget()
                }) { Text("Forget", color = Cards.Red, style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { forgetting = false }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
    if (licences) LicencesDialog(onClose = { licences = false })
}

/**
 * "Check for updates" under the version (asks GitHub only on this tap): Checking…, Up to date,
 * "Update to 1.M", the download's progress, then "Install 1.M" (the installer opens by itself
 * when the download ends; the row is there to open it again).
 */
@Composable
private fun UpdateRow(update: UpdateUi, onCheck: () -> Unit, onUpdate: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val (label, action) = when (update) {
        UpdateUi.Idle, UpdateUi.UpToDate -> "Check for updates" to onCheck
        UpdateUi.Checking -> "Checking…" to null
        is UpdateUi.Available -> "Update to ${update.update.versionName}" to onUpdate
        is UpdateUi.Downloading -> "Downloading ${update.update.versionName}…" to null
        is UpdateUi.Ready -> "Install ${update.update.versionName}" to onUpdate
    }
    val offer = update is UpdateUi.Available || update is UpdateUi.Ready
    GroupRow(
        first = false,
        last = false,
        modifier = Modifier
            .testTag(SettingsTags.UPDATE)
            .then(
                if (action != null) {
                    Modifier
                        .pressedOverlay(source, groupShape(false, false))
                        .clickable(source, indication = null, role = Role.Button, onClick = action)
                } else {
                    Modifier
                },
            )
            .heightIn(min = 56.dp),
        dividerStart = 52.dp,
    ) {
        Icon(
            if (offer) Icons.Rounded.Download else Icons.Rounded.SystemUpdate,
            contentDescription = null,
            tint = if (offer) Cards.Teal else Cards.Muted,
            modifier = Modifier.size(22.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (offer) Cards.Teal else Cards.Ink)
            if (update is UpdateUi.Downloading) {
                LinearProgressIndicator(
                    progress = { update.progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    color = Cards.Teal,
                    trackColor = Cards.Panel2,
                )
            }
        }
        when (update) {
            UpdateUi.Checking -> CircularProgressIndicator(Modifier.size(20.dp), color = Cards.Teal, strokeWidth = 2.dp)
            UpdateUi.UpToDate -> Text("Up to date", style = MaterialTheme.typography.bodyMedium, color = Cards.Green)
            is UpdateUi.Downloading -> Text("${(update.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
            else -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
        }
    }
}

private fun LazyListScope.skeletons(group: KnobGroup) {
    items(group.knobs.size, key = { "skeleton-${group.title}-$it" }, contentType = { "skeleton" }) { i ->
        GroupRowSkeleton(first = i == 0, last = i == group.knobs.lastIndex)
    }
}

@Composable
private fun ToggleRow(knob: ToggleKnob, on: Boolean, enabled: Boolean, first: Boolean, last: Boolean, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    GroupRow(
        first,
        last,
        Modifier
            .testTag(SettingsTags.knob(knob.key))
            .pressedOverlay(source, groupShape(first, last))
            .toggleable(on, source, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp),
        dividerStart = 16.dp,
    ) {
        Text(knob.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null, enabled = enabled, colors = cardsSwitchColors())
    }
}

/** "Stay connected": the Switch's awards and Discord messages as notifications while the app is closed. */
@Composable
private fun StayRow(on: Boolean, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    GroupRow(
        true,
        true,
        Modifier
            .testTag(SettingsTags.STAY)
            .pressedOverlay(source, groupShape(true, true))
            .toggleable(on, source, indication = null, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp),
        dividerStart = 16.dp,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Stay connected", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Awards and Discord messages from your Switch, with the app closed. Uses more battery.",
                style = MaterialTheme.typography.bodyMedium,
                color = Cards.Muted,
            )
        }
        Switch(checked = on, onCheckedChange = null, colors = cardsSwitchColors())
    }
}

@Composable
private fun RangeRow(knob: RangeKnob, value: Int?, enabled: Boolean, first: Boolean, last: Boolean, onSet: (Int) -> Unit) {
    var moving by remember { mutableStateOf<Int?>(null) }
    GroupBox(first, last) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(knob.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text((moving ?: value)?.toString() ?: "–", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
        }
        CardsSlider(
            value = value,
            range = knob.range,
            onSet = {
                moving = null
                onSet(it)
            },
            onMove = { moving = it },
            modifier = Modifier.fillMaxWidth().testTag(SettingsTags.knob(knob.key)).semantics { contentDescription = knob.label },
            enabled = enabled,
        )
    }
}

@Composable
private fun ChoiceRow(knob: ChoiceKnob, value: Int?, enabled: Boolean, first: Boolean, last: Boolean, onSet: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    Box {
        GroupRow(
            first,
            last,
            Modifier
                .testTag(SettingsTags.knob(knob.key))
                .pressedOverlay(source, groupShape(first, last))
                .clickable(source, indication = null, enabled = enabled, onClickLabel = "Choose ${knob.label}", role = Role.DropdownList) { open = true }
                .heightIn(min = 56.dp),
            dividerStart = 16.dp,
        ) {
            Text(knob.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                value?.let { knob.options.getOrNull(it) } ?: "–",
                style = MaterialTheme.typography.bodyMedium,
                color = Cards.Teal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = Cards.Panel2,
            shape = RoundedCornerShape(16.dp),
        ) {
            knob.options.forEachIndexed { i, name ->
                DropdownMenuItem(
                    text = { Text(name, style = MaterialTheme.typography.bodyLarge, color = if (i == value) Cards.Teal else Cards.Ink) },
                    trailingIcon = if (i == value) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, tint = Cards.Teal) }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        if (i != value) onSet(i)
                    },
                )
            }
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, first: Boolean, last: Boolean, tint: Color = Cards.Ink, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    GroupRow(
        first,
        last,
        Modifier
            .pressedOverlay(source, groupShape(first, last))
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp),
        dividerStart = 52.dp,
    ) {
        Icon(icon, contentDescription = null, tint = if (tint == Cards.Ink) Cards.Muted else tint, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun LicencesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val ofl = remember(context) { readRaw(context, R.raw.lexend_license) }
    val grotesk = remember(context) { readRaw(context, R.raw.space_grotesk_license) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Cards.Panel2,
        shape = Cards.CardShape,
        title = { Text("Licences", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (l in Licences) {
                    Column {
                        Text(l.name, style = MaterialTheme.typography.titleSmall)
                        Text("${l.what} · ${l.licence}", style = MaterialTheme.typography.bodySmall, color = Cards.Muted)
                    }
                }
                if (ofl.isNotEmpty()) {
                    Text("Lexend's licence", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(ofl, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp), color = Cards.Muted)
                }
                if (grotesk.isNotEmpty()) {
                    Text("Space Grotesk's licence", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(grotesk, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp), color = Cards.Muted)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text("Done", color = Cards.Teal, style = MaterialTheme.typography.labelLarge) }
        },
    )
}

/** A bundled text file, or "" when it can't be read. */
private fun readRaw(context: android.content.Context, id: Int): String = try {
    context.resources.openRawResource(id).bufferedReader().use { it.readText() }
} catch (e: Exception) {
    ""
}
