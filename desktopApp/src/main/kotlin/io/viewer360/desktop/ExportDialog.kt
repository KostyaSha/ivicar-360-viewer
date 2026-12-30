package io.viewer360.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import io.viewer360.model.PartRole
import io.viewer360.renderer.ModelEntry
import io.viewer360.renderer.Vehicle
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File
import javax.swing.JFileChooser

internal fun folderChooser(lang: Language) = JFileChooser().apply {
    locale = lang.locale
    updateUI()
    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
}

internal fun chooseExportFolder(owner: Frame?, lang: Language): File? {
    val dialog = folderChooser(lang).apply { dialogTitle = lang.exportFolder }
    val parent = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow ?: owner
    return if (dialog.showDialog(parent, lang.saveHere) == JFileChooser.APPROVE_OPTION) dialog.selectedFile else null
}

@Composable
internal fun ExportAction(
    vehicle: Vehicle?, entries: List<ModelEntry>, service: Ivicar, enabled: Boolean,
    chooseFolder: () -> File?, open: (File) -> Unit,
) {
    val lang = LocalLanguage.current
    var visible by remember { mutableStateOf(false) }
    Action(lang.exportAction, enabled = enabled) { visible = true }
    if (!visible) return

    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<String?>(null) }
    var stop by remember { mutableStateOf(false) }
    var batch by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<SavedBin?>(null) }
    var report by remember { mutableStateOf<ExportReport?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val busy = progress != null
    val current = saved
    val summary = report
    val eligible = vehicle?.bin != null && vehicle.scene.nodes.any { it.role == PartRole.TRUNK }

    fun start(all: Boolean) {
        val parent = chooseFolder() ?: return
        batch = all
        progress = lang.checkingModel
        scope.launch {
            try {
                if (all) {
                    report = withContext(Dispatchers.IO) {
                        exportLibrary(parent, service, entries, lang) { index, total, name ->
                            withContext(Dispatchers.Main) {
                                progress = "${lang.sourceProgress(index, total)} · $name"
                                !stop
                            }
                        }
                    }
                } else {
                    saved = withContext(Dispatchers.IO) { vehicle?.exportBin(parent) }
                    if (saved == null) failure = lang.noLid
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failure = lang.diagnostic(e.message ?: e.toString())
            } finally {
                progress = null
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) visible = false },
        title = { Text(when {
            busy -> lang.exportBin
            failure != null -> lang.exportFailed
            current != null -> lang.binSaved
            summary != null -> if (stop) lang.exportStopped else lang.librarySaved
            else -> lang.exportBin
        }) },
        text = {
            Column(Modifier.widthIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    busy -> {
                        Text(if (stop) lang.finishingArchive else progress.orEmpty())
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    failure != null -> Text(failure.orEmpty())
                    current != null -> {
                        Text(if (current.addedAxis) lang.verifiedAxis else lang.keptAxis)
                        Text("${lang.meshesSplit} ${current.splits} · ${lang.partsAttached} ${current.attachments}")
                        if (current.missing.isNotEmpty()) Text("${lang.missingTextures} · ${current.missing.joinToString()}")
                        SelectionContainer { Text(current.file.path, color = Muted, fontSize = 13.sp) }
                    }
                    summary != null -> {
                        Text(lang.results(summary.saved, summary.skipped, summary.errors))
                        if (summary.incomplete > 0) Text(lang.incomplete(summary.incomplete))
                        Text(lang.reportHint)
                        SelectionContainer { Text(summary.directory.path, color = Muted, fontSize = 13.sp) }
                    }
                    else -> {
                        Text(lang.exportHint)
                        Action(lang.currentModel, enabled = eligible, emphasis = eligible,
                            modifier = Modifier.fillMaxWidth()) { start(false) }
                        Text(when {
                            vehicle?.bin == null -> lang.openForExport
                            !eligible -> lang.noLid
                            else -> vehicle.title
                        }, color = Muted, fontSize = 13.sp)
                        Divider(color = Line)
                        Action(lang.entireLibrary, modifier = Modifier.fillMaxWidth()) { start(true) }
                        Text(lang.libraryHint, color = Muted, fontSize = 13.sp)
                    }
                }
            }
        },
        buttons = {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                if (busy) {
                    if (batch) Action(lang.stop, enabled = !stop) { stop = true }
                } else {
                    Action(lang.close) { visible = false }
                    if (current != null) Action(lang.openBin, emphasis = true) {
                        visible = false
                        open(current.file)
                    }
                }
            }
        },
    )
}
