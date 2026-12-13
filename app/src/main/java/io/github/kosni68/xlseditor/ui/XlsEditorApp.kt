package io.github.kosni68.xlseditor.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kosni68.xlseditor.core.SpreadsheetFormat
import io.github.kosni68.xlseditor.editor.EditorEvent
import io.github.kosni68.xlseditor.editor.EditorViewModel
import kotlinx.coroutines.launch

/** "Create document" picker whose MIME type is chosen at launch (.xls, .xlsx or .csv). */
class CreateDocument : ActivityResultContract<CreateDocument.Request, Uri?>() {
    data class Request(val name: String, val mimeType: String)

    override fun createIntent(context: Context, input: Request): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mimeType)
            .putExtra(Intent.EXTRA_TITLE, input.name)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

@Composable
fun XlsEditorApp(vm: EditorViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::open)
    }
    val saveLauncher = rememberLauncherForActivityResult(CreateDocument()) { vm.onSaveAsResult(it) }
    val csvLauncher = rememberLauncherForActivityResult(CreateDocument()) { vm.onExportCsvResult(it) }

    LaunchedEffect(vm) {
        vm.eventFlow.collect { event ->
            when (event) {
                is EditorEvent.Message -> launch { snackbar.showSnackbar(event.text) }
                is EditorEvent.SaveAs -> try {
                    saveLauncher.launch(CreateDocument.Request(event.name, event.mimeType))
                } catch (_: ActivityNotFoundException) {
                    vm.onSaveAsResult(null)
                }
                is EditorEvent.ExportCsv -> try {
                    csvLauncher.launch(CreateDocument.Request(event.name, "text/csv"))
                } catch (_: ActivityNotFoundException) {
                    // No document provider on this device: nothing to export to.
                }
            }
        }
    }

    val state = vm.state
    if (state.doc != null && state.sheet != null) {
        EditorScreen(vm, snackbar)
    } else {
        val recent by vm.recentFiles.collectAsStateWithLifecycle()
        HomeScreen(
            recent = recent,
            opening = state.opening,
            snackbar = snackbar,
            onOpen = {
                try {
                    openLauncher.launch(SpreadsheetFormat.OPENABLE_MIME_TYPES.toTypedArray())
                } catch (_: ActivityNotFoundException) {
                    // No document provider on this device.
                }
            },
            onNewXlsx = { vm.newDocument(SpreadsheetFormat.XLSX) },
            onNewXls = { vm.newDocument(SpreadsheetFormat.XLS) },
            onOpenRecent = vm::openRecent,
            onRemoveRecent = vm::removeRecent,
            onClearRecent = vm::clearRecents,
        )
    }

    state.password?.let { PasswordDialog(it, onSubmit = vm::submitPassword, onDismiss = vm::cancelPassword) }
    state.unsaved?.let {
        UnsavedDialog(
            name = state.doc?.name.orEmpty(),
            onSave = vm::onUnsavedSave,
            onDiscard = vm::onUnsavedDiscard,
            onDismiss = vm::onUnsavedCancel,
        )
    }
}
