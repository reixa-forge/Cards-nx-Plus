package dev.reixaforge.cardsnx.ui.files

import android.Manifest
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.reixaforge.cardsnx.data.DownloadUi
import dev.reixaforge.cardsnx.data.FilesModel
import dev.reixaforge.cardsnx.data.FolderState
import dev.reixaforge.cardsnx.data.SdEntry
import dev.reixaforge.cardsnx.data.SwitchFiles
import dev.reixaforge.cardsnx.data.sdChild
import dev.reixaforge.cardsnx.data.sdCrumbs
import dev.reixaforge.cardsnx.data.sdNameOk
import dev.reixaforge.cardsnx.data.sdProtected
import dev.reixaforge.cardsnx.data.sizeText
import dev.reixaforge.cardsnx.ui.album.saveNeedsPermission
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.GroupRowSkeleton
import dev.reixaforge.cardsnx.ui.components.Meter
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.components.groupShape
import dev.reixaforge.cardsnx.ui.components.pressedOverlay
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.rememberLocalDate
import dev.reixaforge.cardsnx.ui.theme.Cards

object FilesTags {
    const val SCREEN = "files"
    const val LIST = "files-list"
    const val BACK = "files-back"
    const val DOWNLOAD = "files-download"
    const val ADD = "files-add"
    const val CONFIRM = "files-confirm"
    const val NAME = "files-name"
    fun row(name: String) = "files-row-$name"
    fun more(name: String) = "files-more-$name"
}

/**
 * The Switch's SD card, read-only, over the whole app: folders open on tap, a file asks before it
 * downloads to Download/CardsNX. Back goes up a folder, then closes. A download goes on when the
 * screen closes ([model] lives with the app); its progress shows here with a Stop button.
 */
@Composable
fun FilesScreen(model: FilesModel, onClose: () -> Unit) {
    val folder by model.folder.collectAsStateWithLifecycle()
    val download by model.download.collectAsStateWithLifecycle()
    val haptics = rememberHaptics()
    val context = LocalContext.current
    // Android 8–9: the file waiting for the storage answer (by name, in the folder on screen).
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val currentFolder by rememberUpdatedState(folder)
    var asking by remember { mutableStateOf<SdEntry?>(null) }
    var adding by remember { mutableStateOf(false) }       // the + menu
    var naming by remember { mutableStateOf<Naming?>(null) } // new folder / rename
    var deleting by remember { mutableStateOf<SdEntry?>(null) }
    val canAdd = !sdProtected(sdChild(folder.path, "x"))
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        var name: String? = null
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (e: Exception) {
            // (unreadable: said below)
        }
        val n = name
        when {
            n == null || size < 0 -> model.say("Couldn't read that file on this phone")
            !sdNameOk(n) -> model.say("Your Switch can't take the name $n")
            (currentFolder.state as? FolderState.Ready)?.entries?.any { it.name.equals(n, ignoreCase = true) } == true ->
                model.say("There's already a $n here")
            model.startUpload(n, size) { resolver.openInputStream(uri) } -> haptics.confirm()
            else -> model.say("Wait for the file transfer to finish first")
        }
    }

    val start = { e: SdEntry ->
        if (model.startDownload(e)) haptics.confirm() else haptics.reject()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val name = pending
        pending = null
        val entry = (currentFolder.state as? FolderState.Ready)?.entries?.firstOrNull { it.name == name && !it.dir }
        if (granted && entry != null) start(entry) else if (!granted) haptics.reject()
    }

    // Opened: the folder it was on, loaded again (it may have changed since).
    LaunchedEffect(model) { model.reload() }
    BackHandler { if (!model.up()) onClose() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Cards.Night)
            .clickable(remember { MutableInteractionSource() }, indication = null) {} // (nothing under it takes taps)
            .testTag(FilesTags.SCREEN),
    ) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 6.dp, end = 18.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, modifier = Modifier.testTag(FilesTags.BACK)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close")
            }
            Text("Files", style = MaterialTheme.typography.headlineMedium, maxLines = 1, modifier = Modifier.weight(1f))
            if (canAdd && folder.state is FolderState.Ready) {
                Box {
                    IconButton(onClick = { haptics.tick(); adding = true }, modifier = Modifier.testTag(FilesTags.ADD)) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add")
                    }
                    DropdownMenu(expanded = adding, onDismissRequest = { adding = false }, containerColor = Cards.Panel2) {
                        DropdownMenuItem(
                            text = { Text("Upload a file") },
                            leadingIcon = { Icon(Icons.Rounded.Upload, contentDescription = null) },
                            onClick = {
                                adding = false
                                try {
                                    pick.launch(arrayOf("*/*"))
                                } catch (e: android.content.ActivityNotFoundException) {
                                    model.say("No app on this phone can pick a file")
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("New folder") },
                            leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, contentDescription = null) },
                            onClick = {
                                adding = false
                                naming = Naming(null, "")
                            },
                        )
                    }
                }
            }
        }
        Crumbs(folder.path) { haptics.tick(); model.open(it) }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val s = folder.state) {
                FolderState.Loading -> LazyColumn(contentPadding = PaddingValues(18.dp), userScrollEnabled = false) {
                    items(6) { i -> GroupRowSkeleton(first = i == 0, last = i == 5) }
                }
                is FolderState.Failed -> Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    MutedText(FilesModel.folderText(s.error))
                    SoftButton("Try again", onClick = { haptics.tick(); model.reload() })
                }
                is FolderState.Ready -> FolderList(
                    path = folder.path,
                    entries = s.entries,
                    truncated = s.truncated,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (download != null) 96.dp else 24.dp,
                    onFolder = { haptics.tick(); model.open(it) },
                    onFile = { haptics.tick(); asking = it },
                    onRename = { naming = Naming(it, it.name) },
                    onDelete = { deleting = it },
                )
            }
            download?.let { d ->
                DownloadBar(
                    d,
                    Modifier.align(Alignment.BottomCenter).padding(
                        start = 14.dp,
                        end = 14.dp,
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp,
                    ),
                    onStop = { haptics.tick(); model.cancelDownload() },
                )
            }
        }
    }

    naming?.let { n ->
        val entries = (folder.state as? FolderState.Ready)?.entries.orEmpty()
        NameDialog(
            n,
            taken = { t -> entries.any { it.name.equals(t, ignoreCase = true) } },
            onDone = { name ->
                naming = null
                haptics.tick()
                if (n.entry == null) model.makeFolder(name) else model.rename(n.entry, name)
            },
            onCancel = { naming = null },
        )
    }

    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            title = { Text("Delete ${e.name}?", style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    if (e.dir) "This folder and everything in it go from your Switch's SD card. This can't be undone."
                    else "It goes from your Switch's SD card. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cards.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    haptics.tick()
                    model.delete(e)
                }, modifier = Modifier.testTag(FilesTags.CONFIRM)) { Text("Delete", color = Cards.Red, style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
            },
        )
    }

    asking?.let { e ->
        val busy = download != null
        AlertDialog(
            onDismissRequest = { asking = null },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            title = { Text(e.name, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    if (busy) "Another file is on its way. Wait for it to finish, or stop it."
                    else "Download ${sizeText(e.size)} to Download/$DOWNLOAD_FOLDER on this phone?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cards.Muted,
                )
            },
            confirmButton = {
                if (!busy) {
                    TextButton(onClick = {
                        asking = null
                        if (saveNeedsPermission(context)) {
                            pending = e.name
                            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            start(e)
                        }
                    }, modifier = Modifier.testTag(FilesTags.DOWNLOAD)) {
                        Text("Download", color = Cards.Teal, style = MaterialTheme.typography.labelLarge)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { asking = null }) {
                    Text(if (busy) "OK" else "Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }
}

/** The name dialog: a new folder ([entry] null) or a new name for [entry]. */
private data class Naming(val entry: SdEntry?, val start: String)

@Composable
private fun NameDialog(naming: Naming, taken: (String) -> Boolean, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember(naming) { mutableStateOf(naming.start) }
    val name = text.trim()
    val problem = when {
        name.isEmpty() -> null
        !sdNameOk(name) -> "Not with / \\ : in it"
        name != naming.entry?.name && taken(name) -> "That name is taken"
        else -> null
    }
    val ok = name.isNotEmpty() && problem == null && name != naming.entry?.name
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Cards.Panel2,
        shape = Cards.CardShape,
        title = { Text(if (naming.entry == null) "New folder" else "Rename", style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(255) },
                singleLine = true,
                isError = problem != null,
                supportingText = { if (problem != null) Text(problem) },
                modifier = Modifier.fillMaxWidth().testTag(FilesTags.NAME),
            )
        },
        confirmButton = {
            TextButton(onClick = { onDone(name) }, enabled = ok, modifier = Modifier.testTag(FilesTags.CONFIRM)) {
                Text(if (naming.entry == null) "Make" else "Rename", color = if (ok) Cards.Teal else Cards.Muted, style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
        },
    )
}

/** Where the folder is: "SD card › switch › CardsNX", each one tappable, kept scrolled to the end. */
@Composable
private fun Crumbs(path: String, onOpen: (String) -> Unit) {
    val crumbs = remember(path) { sdCrumbs(path) }
    val state = rememberLazyListState()
    LaunchedEffect(crumbs.size) { state.scrollToItem(crumbs.lastIndex) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(crumbs, key = { _, c -> c.second }) { i, (label, at) ->
            val last = i == crumbs.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(18.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) Cards.Ink else Cards.Teal,
                    maxLines = 1,
                    modifier = Modifier
                        .clickable(enabled = !last, role = Role.Button) { onOpen(at) }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderList(
    path: String,
    entries: List<SdEntry>,
    truncated: Boolean,
    bottom: androidx.compose.ui.unit.Dp,
    onFolder: (String) -> Unit,
    onFile: (SdEntry) -> Unit,
    onRename: (SdEntry) -> Unit,
    onDelete: (SdEntry) -> Unit,
) {
    val date = rememberLocalDate()
    // A new folder starts at its top.
    val state = remember(path) { androidx.compose.foundation.lazy.LazyListState() }
    LazyColumn(
        Modifier.fillMaxSize().testTag(FilesTags.LIST),
        state = state,
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = bottom),
    ) {
        if (entries.isEmpty()) {
            item(key = "empty") { MutedText("This folder is empty.", Modifier.padding(top = 8.dp)) }
        }
        // (by position too: two broken names can both read "x\uFFFD" once repaired)
        itemsIndexed(entries, key = { i, e -> "$i/${e.name}" }, contentType = { _, e -> e.dir }) { i, e ->
            val first = i == 0
            val last = i == entries.lastIndex
            val source = remember { MutableInteractionSource() }
            GroupRow(
                first,
                last,
                Modifier
                    .pressedOverlay(source, groupShape(first, last))
                    .clickable(source, indication = null, role = Role.Button) {
                        if (e.dir) onFolder(sdChild(path, e.name)) else onFile(e)
                    }
                    .heightIn(min = 56.dp)
                    .testTag(FilesTags.row(e.name)),
                dividerStart = 52.dp,
            ) {
                Icon(
                    if (e.dir) Icons.Rounded.Folder else Icons.Rounded.Description,
                    contentDescription = null,
                    tint = if (e.dir) Cards.Teal else Cards.Muted,
                    modifier = Modifier.size(24.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val info = listOfNotNull(
                        if (e.dir) null else sizeText(e.size),
                        if (e.mtime > 0) date(e.mtime * 1000) else null,
                    ).joinToString(" · ")
                    if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 1)
                }
                Icon(
                    if (e.dir) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.Rounded.Download,
                    contentDescription = null,
                    tint = Cards.Muted,
                    modifier = Modifier.size(20.dp),
                )
                if (!sdProtected(sdChild(path, e.name))) RowMenu(e, onRename, onDelete)
            }
        }
        if (truncated) {
            item(key = "truncated") {
                MutedText("Only the first ${SwitchFiles.MAX_ENTRIES} are shown.", Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** A row's ⋮: Rename, Delete (not on protected ones). */
@Composable
private fun RowMenu(e: SdEntry, onRename: (SdEntry) -> Unit, onDelete: (SdEntry) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(36.dp).testTag(FilesTags.more(e.name))) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "More for ${e.name}", tint = Cards.Muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Cards.Panel2) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = null) },
                onClick = { open = false; onRename(e) },
            )
            DropdownMenuItem(
                text = { Text("Delete", color = Cards.Red) },
                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Cards.Red) },
                onClick = { open = false; onDelete(e) },
            )
        }
    }
}

@Composable
private fun DownloadBar(d: DownloadUi, modifier: Modifier, onStop: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Cards.Panel2, Cards.TileShape)
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(d.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                (if (d.upload) "Sending: " else "") + if (d.total > 0) "${sizeText(d.done)} of ${sizeText(d.total)}" else sizeText(d.done),
                style = MaterialTheme.typography.bodySmall,
                color = Cards.Muted,
            )
            Spacer(Modifier.height(8.dp))
            Meter(d.fraction, Modifier.fillMaxWidth().height(6.dp))
        }
        IconButton(onClick = onStop) { Icon(Icons.Rounded.Close, contentDescription = if (d.upload) "Stop upload" else "Stop download", tint = Cards.Muted) }
    }
}
