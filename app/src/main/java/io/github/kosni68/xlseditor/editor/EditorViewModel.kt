package io.github.kosni68.xlseditor.editor

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.kosni68.xlseditor.R
import io.github.kosni68.xlseditor.XlsEditorApplication
import io.github.kosni68.xlseditor.core.CellPos
import io.github.kosni68.xlseditor.core.CellRange
import io.github.kosni68.xlseditor.core.CellStyleView
import io.github.kosni68.xlseditor.core.Clip
import io.github.kosni68.xlseditor.core.EditException
import io.github.kosni68.xlseditor.core.PasswordRequiredException
import io.github.kosni68.xlseditor.core.SheetSnapshot
import io.github.kosni68.xlseditor.core.SpreadsheetDocument
import io.github.kosni68.xlseditor.core.SpreadsheetFormat
import io.github.kosni68.xlseditor.core.StylePatch
import io.github.kosni68.xlseditor.core.UnsupportedFileException
import io.github.kosni68.xlseditor.core.parseA1
import io.github.kosni68.xlseditor.data.RecentFile
import io.github.kosni68.xlseditor.ui.grid.GridState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

/** The open document as the screen shows it. */
@Immutable
data class DocInfo(
    /** Null for a new document never saved. */
    val uri: Uri?,
    val name: String,
    val format: SpreadsheetFormat,
    /** False when the app may only read the file: saving then asks for a new file. */
    val canWrite: Boolean,
    val modified: Boolean,
    val encrypted: Boolean,
    val sheets: List<String>,
    val activeSheet: Int,
    val canUndo: Boolean,
    val canRedo: Boolean,
)

data class PasswordRequest(val uri: Uri, val name: String, val wrong: Boolean)

/** What to do once the user has decided about unsaved changes. */
sealed interface PendingAction {
    data object Close : PendingAction
    data class Open(val uri: Uri) : PendingAction
    data class New(val format: SpreadsheetFormat) : PendingAction
}

/** Destructive actions waiting for confirmation. */
sealed interface Confirmation {
    data class DeleteRows(val from: Int, val count: Int) : Confirmation
    data class DeleteColumns(val from: Int, val count: Int) : Confirmation
    data class DeleteSheet(val index: Int, val name: String) : Confirmation
}

data class SearchState(val query: String = "", val results: List<CellPos> = emptyList(), val index: Int = -1)

@Immutable
data class EditorState(
    /** Name of the file being opened, while it loads. */
    val opening: String? = null,
    val doc: DocInfo? = null,
    val sheet: SheetSnapshot? = null,
    val selection: Selection = Selection.INITIAL,
    /** Text of the active cell for the formula bar, valid when [cellTextFor] is the active cell. */
    val cellText: String = "",
    val cellTextFor: CellPos? = null,
    val busy: Boolean = false,
    val password: PasswordRequest? = null,
    val unsaved: PendingAction? = null,
    val confirm: Confirmation? = null,
    val search: SearchState? = null,
    /** Incremented to move the focus to the formula bar. */
    val focusEditor: Long = 0,
) {
    val activeStyle: CellStyleView
        get() = sheet?.styleAt(selection.active.row, selection.active.col) ?: CellStyleView()
}

sealed interface EditorEvent {
    data class Message(val text: String) : EditorEvent
    data class SaveAs(val name: String, val mimeType: String) : EditorEvent
    data class ExportCsv(val name: String) : EditorEvent
}

/**
 * Owns the open [SpreadsheetDocument]. POI is not thread-safe, so every call on the
 * document runs on one worker thread, in order; the UI only sees immutable snapshots.
 */
class EditorViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as XlsEditorApplication
    private val files = app.files
    private val recents = app.recents
    val recentFiles: StateFlow<List<RecentFile>> = recents.items

    // Formula evaluation and big workbooks recurse deeply: give the worker a large stack.
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(null, task, "workbook", WORKER_STACK_SIZE).apply { isDaemon = true }
    }
    private val worker = executor.asCoroutineDispatcher()

    /** Set on the main thread, used on the worker. */
    @Volatile
    private var document: SpreadsheetDocument? = null

    var state by mutableStateOf(EditorState())
        private set

    /** Formula-bar text being typed, null when not editing. */
    var draft by mutableStateOf<TextFieldValue?>(null)
        private set
    private var draftTarget: CellPos? = null
    /** Text the draft started from; null when typed over, so it is always written. */
    private var draftOriginal: String? = null

    private val events = Channel<EditorEvent>(Channel.BUFFERED)
    val eventFlow: Flow<EditorEvent> = events.receiveAsFlow()

    private var clip: Clip? = null
    private var clipboardTextAtCopy: String? = null
    private var pendingAfterSave: PendingAction? = null
    private val sheetSelections = HashMap<Int, Selection>()
    private var cellTextJob: Job? = null
    private var searchJob: Job? = null

    /** Scroll position and zoom of the grid; kept here so they survive rotation. */
    val grid = GridState()

    private class Published(
        val sheets: List<String>,
        val active: Int,
        val modified: Boolean,
        val encrypted: Boolean,
        val canUndo: Boolean,
        val canRedo: Boolean,
        val snapshot: SheetSnapshot,
    )

    private fun SpreadsheetDocument.publish() =
        Published(sheetNames, activeSheet, isModified, isPasswordProtected, canUndo, canRedo, snapshot())

    // ---- Opening and closing --------------------------------------------------------------

    fun open(uri: Uri) {
        if (guardUnsaved(PendingAction.Open(uri))) return
        load(uri, null)
    }

    fun openRecent(file: RecentFile) = open(file.uri.toUri())

    fun newDocument(format: SpreadsheetFormat) {
        if (guardUnsaved(PendingAction.New(format))) return
        create(format)
    }

    fun requestClose() {
        if (guardUnsaved(PendingAction.Close)) return
        close()
    }

    fun submitPassword(password: String) {
        val request = state.password ?: return
        state = state.copy(password = null)
        load(request.uri, password)
    }

    fun cancelPassword() {
        state = state.copy(password = null)
    }

    fun onUnsavedSave() {
        val action = state.unsaved ?: return
        state = state.copy(unsaved = null)
        pendingAfterSave = action
        save()
    }

    fun onUnsavedDiscard() {
        val action = state.unsaved ?: return
        state = state.copy(unsaved = null)
        run(action)
    }

    fun onUnsavedCancel() {
        state = state.copy(unsaved = null)
    }

    private fun guardUnsaved(action: PendingAction): Boolean {
        // Text still in the formula bar counts as a change: it is written just below,
        // but the document only reports it as modified once the worker has run.
        val typing = draft?.let { it.text != draftOriginal } == true
        commitDraft()
        if (state.doc?.modified != true && !typing) return false
        state = state.copy(unsaved = action)
        return true
    }

    private fun run(action: PendingAction) {
        when (action) {
            PendingAction.Close -> close()
            is PendingAction.Open -> load(action.uri, null)
            is PendingAction.New -> create(action.format)
        }
    }

    private fun load(uri: Uri, password: String?) {
        launchTracked {
            val info = withContext(Dispatchers.IO) { files.info(uri) }
            val name = info.name ?: str(R.string.default_document_name)
            state = state.copy(opening = name, password = null)
            val result = withContext(worker) {
                runCatching {
                    val doc = files.openInput(uri).use { SpreadsheetDocument.open(it.buffered(), password, Locale.getDefault()) }
                    doc to doc.publish()
                }
            }
            state = state.copy(opening = null)
            result.onSuccess { (doc, published) ->
                val (persisted, canWrite) = withContext(Dispatchers.IO) {
                    val kept = files.takePermission(uri) || files.hasPersistedPermission(uri)
                    kept to files.info(uri).canWrite
                }
                if (persisted) addRecent(uri, name)
                show(doc, uri, name, canWrite, published)
            }.onFailure { e ->
                when {
                    e is PasswordRequiredException -> state = state.copy(password = PasswordRequest(uri, name, e.wrongPassword))
                    (e is SecurityException || e is FileNotFoundException) && recentFiles.value.any { it.uri == uri.toString() } -> {
                        recents.remove(uri.toString())
                        message(str(R.string.msg_recent_unavailable))
                    }
                    else -> message(describe(e))
                }
            }
        }
    }

    private fun create(format: SpreadsheetFormat) {
        launchTracked {
            val (doc, published) = withContext(worker) {
                SpreadsheetDocument.create(format, Locale.getDefault()).let { it to it.publish() }
            }
            show(doc, null, str(R.string.default_document_name) + "." + format.extension, canWrite = false, published)
        }
    }

    private fun show(doc: SpreadsheetDocument, uri: Uri?, name: String, canWrite: Boolean, p: Published) {
        document = doc
        draft = null
        draftTarget = null
        sheetSelections.clear()
        grid.resetAll()
        state = EditorState(
            doc = DocInfo(uri, name, doc.format, canWrite, p.modified, p.encrypted, p.sheets, p.active, p.canUndo, p.canRedo),
            sheet = p.snapshot,
            selection = Selection.cell(p.snapshot, 0, 0),
        )
        loadCellText()
    }

    private fun close() {
        document = null
        draft = null
        draftTarget = null
        sheetSelections.clear()
        state = EditorState()
    }

    // ---- Recent files ---------------------------------------------------------------------

    fun removeRecent(file: RecentFile) {
        recents.remove(file.uri)
        releaseUnlessOpen(file.uri)
    }

    fun clearRecents() {
        recents.clear().forEach { releaseUnlessOpen(it.uri) }
    }

    private fun addRecent(uri: Uri, name: String) {
        recents.add(uri.toString(), name).forEach { releaseUnlessOpen(it.uri) }
    }

    private fun releaseUnlessOpen(uri: String) {
        if (state.doc?.uri?.toString() != uri) files.releasePermission(uri.toUri())
    }

    // ---- Selection ------------------------------------------------------------------------

    fun selectCell(row: Int, col: Int) {
        val sheet = state.sheet ?: return
        setSelection(Selection.cell(sheet, row, col), reveal = false)
    }

    fun extendSelection(row: Int, col: Int) {
        val sheet = state.sheet ?: return
        setSelection(Selection.extend(sheet, state.selection, CellPos(row, col)), reveal = false)
    }

    fun selectRows(from: Int, to: Int) {
        val sheet = state.sheet ?: return
        setSelection(Selection.rows(sheet, from, to), reveal = false)
    }

    fun selectColumns(from: Int, to: Int) {
        val sheet = state.sheet ?: return
        setSelection(Selection.columns(sheet, from, to), reveal = false)
    }

    fun selectAll() {
        val sheet = state.sheet ?: return
        setSelection(Selection.all(sheet), reveal = false)
    }

    /** Moves the active cell (arrow keys, Enter, Tab), or the end of the selection with [extend]. */
    fun moveBy(rows: Int, cols: Int, extend: Boolean = false) {
        val sheet = state.sheet ?: return
        val selection = state.selection
        if (extend) {
            val to = CellPos(selection.focus.row + rows, selection.focus.col + cols)
            setSelection(Selection.extend(sheet, selection, to).let { it.copy(focus = clamp(it.focus, sheet)) }, reveal = true)
            return
        }
        val base = selection.active
        val merged = sheet.mergedAt(base.row, base.col)
        val row = when {
            rows > 0 -> (merged?.lastRow ?: base.row) + rows
            rows < 0 -> (merged?.firstRow ?: base.row) + rows
            else -> base.row
        }
        val col = when {
            cols > 0 -> (merged?.lastCol ?: base.col) + cols
            cols < 0 -> (merged?.firstCol ?: base.col) + cols
            else -> base.col
        }
        setSelection(Selection.cell(sheet, row, col), reveal = true)
    }

    /** Selects a cell or range typed as "B12" or "A1:C5"; false when the text is not one. */
    fun goTo(reference: String): Boolean {
        val sheet = state.sheet ?: return false
        val parts = reference.trim().split(':')
        val first = parseA1(parts[0])
        val last = if (parts.size == 2) parseA1(parts[1]) else first
        if (parts.size > 2 || first == null || last == null ||
            maxOf(first.row, last.row) >= sheet.maxRows || maxOf(first.col, last.col) >= sheet.maxColumns
        ) {
            message(str(R.string.msg_invalid_reference))
            return false
        }
        val range = CellRange.between(first.row, first.col, last.row, last.col)
        val selection = if (range.isSingleCell) Selection.cell(sheet, first.row, first.col) else Selection.range(sheet, range)
        setSelection(selection, reveal = true)
        return true
    }

    private fun setSelection(selection: Selection, reveal: Boolean) {
        if (draft != null) commitDraft()
        val activeChanged = selection.active != state.selection.active
        state = state.copy(selection = selection)
        if (reveal) requestReveal(if (selection.mode == Selection.Mode.CELLS) selection.focus else selection.active)
        if (activeChanged || state.cellTextFor != selection.active) loadCellText()
    }

    private fun clamp(pos: CellPos, sheet: SheetSnapshot) =
        CellPos(pos.row.coerceIn(0, sheet.maxRows - 1), pos.col.coerceIn(0, sheet.maxColumns - 1))

    private fun requestReveal(pos: CellPos) {
        grid.reveal(pos.row, pos.col)
    }

    private fun loadCellText() {
        val doc = document ?: return
        val target = state.selection.active
        cellTextJob?.cancel()
        cellTextJob = launchTracked {
            val text = withContext(worker) { runCatching { doc.editText(target.row, target.col) }.getOrDefault("") }
            if (document === doc && state.selection.active == target) {
                state = state.copy(cellText = text, cellTextFor = target)
            }
        }
    }

    // ---- Formula bar ----------------------------------------------------------------------

    /** Starts editing the active cell, with its content or with [initial] typed over it. */
    fun startEditing(initial: String? = null) {
        if (state.doc == null) return
        val current = currentCellText()
        val text = initial ?: current
        draftTarget = state.selection.active
        draftOriginal = if (initial == null) current else null
        draft = TextFieldValue(text, TextRange(text.length))
        state = state.copy(focusEditor = state.focusEditor + 1)
    }

    fun updateDraft(value: TextFieldValue) {
        if (state.doc == null) return
        if (draft == null) {
            draftTarget = state.selection.active
            draftOriginal = currentCellText()
        }
        draft = value
    }

    fun cancelEditing() {
        draft = null
        draftTarget = null
    }

    /** Writes the typed text in its cell, then optionally moves the active cell. */
    fun commitDraft(moveRows: Int = 0, moveCols: Int = 0) {
        val value = draft
        val target = draftTarget
        draft = null
        draftTarget = null
        if (value != null && target != null && value.text != draftOriginal) {
            perform(reveal = false) {
                setCell(target.row, target.col, value.text)
                null
            }
        }
        if (moveRows != 0 || moveCols != 0) moveBy(moveRows, moveCols)
    }

    private fun currentCellText(): String =
        if (state.cellTextFor == state.selection.active) state.cellText else ""

    // ---- Cell edits -----------------------------------------------------------------------

    fun applyStyle(patch: StylePatch) {
        commitDraft()
        val range = state.selection.range
        perform(reveal = false) {
            applyStyle(range, patch)
            null
        }
    }

    fun clearContents() {
        commitDraft()
        val range = state.selection.range
        perform(reveal = false) {
            clearContents(range)
            null
        }
    }

    fun undo() {
        if (draft != null) {
            cancelEditing()
            return
        }
        perform { undo() }
    }

    fun redo() {
        commitDraft()
        perform { redo() }
    }

    fun copy(cut: Boolean = false) {
        commitDraft()
        val doc = document ?: return
        val range = state.selection.range
        launchTracked {
            val result = withContext(worker) { runCatching { doc.copy(range) } }
            if (document !== doc) return@launchTracked
            result.onSuccess { copied ->
                clip = copied
                val placed = putOnClipboard(copied.text)
                clipboardTextAtCopy = if (placed) copied.text else readClipboard()
                when {
                    !placed -> message(str(R.string.msg_clipboard_too_large))
                    // Android 13+ confirms copies itself.
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> {
                        val count = copied.range.cellCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        message(plural(R.plurals.cells_copied, count))
                    }
                }
                if (cut) {
                    perform(reveal = false) {
                        clearContents(copied.range)
                        null
                    }
                }
            }.onFailure { message(describe(it)) }
        }
    }

    fun paste() {
        commitDraft()
        val target = state.selection.range.topLeft
        val system = readClipboard()
        val internal = clip
        when {
            internal != null && (system == null || system == clipboardTextAtCopy) ->
                perform { paste(internal, target.row, target.col) }
            !system.isNullOrEmpty() -> perform { pasteText(system, target.row, target.col) }
            else -> message(str(R.string.msg_clipboard_empty))
        }
    }

    private fun clipboard(): ClipboardManager =
        getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun putOnClipboard(text: String): Boolean {
        if (text.length > MAX_CLIPBOARD_CHARS) return false
        return runCatching { clipboard().setPrimaryClip(ClipData.newPlainText("cells", text)) }.isSuccess
    }

    private fun readClipboard(): String? = runCatching {
        val data = clipboard().primaryClip ?: return null
        if (data.itemCount == 0) return null
        data.getItemAt(0).coerceToText(getApplication()).toString()
    }.getOrNull()

    // ---- Rows, columns and sheets (not undoable) ------------------------------------------

    fun insertRows(below: Boolean) {
        val range = state.selection.range
        structural { insertRows(if (below) range.lastRow + 1 else range.firstRow, range.rowCount) }
    }

    fun insertColumns(right: Boolean) {
        val range = state.selection.range
        structural { insertColumns(if (right) range.lastCol + 1 else range.firstCol, range.colCount) }
    }

    fun requestDeleteRows() {
        val range = state.selection.range
        state = state.copy(confirm = Confirmation.DeleteRows(range.firstRow, range.rowCount))
    }

    fun requestDeleteColumns() {
        val range = state.selection.range
        state = state.copy(confirm = Confirmation.DeleteColumns(range.firstCol, range.colCount))
    }

    fun requestDeleteSheet(index: Int) {
        val name = state.doc?.sheets?.getOrNull(index) ?: return
        state = state.copy(confirm = Confirmation.DeleteSheet(index, name))
    }

    fun confirm() {
        val action = state.confirm ?: return
        state = state.copy(confirm = null)
        when (action) {
            is Confirmation.DeleteRows -> structural { deleteRows(action.from, action.count) }
            is Confirmation.DeleteColumns -> structural { deleteColumns(action.from, action.count) }
            is Confirmation.DeleteSheet -> sheetChange { deleteSheet(action.index) }
        }
    }

    fun dismissConfirmation() {
        state = state.copy(confirm = null)
    }

    fun selectSheet(index: Int) {
        val doc = state.doc ?: return
        if (index == doc.activeSheet || index !in doc.sheets.indices) return
        commitDraft()
        sheetSelections[doc.activeSheet] = state.selection
        perform(reveal = false) {
            selectSheet(index)
            null
        }
    }

    fun addSheet() = sheetChange { addSheet() }

    fun renameSheet(index: Int, name: String) = sheetChange { renameSheet(index, name) }

    fun moveSheet(from: Int, to: Int) = sheetChange { moveSheet(from, to) }

    private fun structural(action: SpreadsheetDocument.() -> Unit) {
        commitDraft()
        val hadHistory = state.doc?.let { it.canUndo || it.canRedo } == true
        perform(reveal = false, onSuccess = { if (hadHistory) message(str(R.string.msg_structure_no_undo)) }) {
            action()
            null
        }
    }

    private fun sheetChange(action: SpreadsheetDocument.() -> Unit) {
        commitDraft()
        sheetSelections.clear()
        perform(reveal = false) {
            action()
            null
        }
    }

    // ---- Search ---------------------------------------------------------------------------

    fun openSearch() {
        commitDraft()
        state = state.copy(search = state.search ?: SearchState())
    }

    fun closeSearch() {
        searchJob?.cancel()
        state = state.copy(search = null)
    }

    fun search(query: String) {
        val sheet = state.sheet ?: return
        state = state.copy(search = SearchState(query))
        searchJob?.cancel()
        if (query.isBlank()) return
        searchJob = launchTracked {
            delay(SEARCH_DEBOUNCE_MS)
            val results = withContext(Dispatchers.Default) { sheet.find(query) }
            state = state.copy(search = SearchState(query, results, if (results.isEmpty()) -1 else 0))
            results.firstOrNull()?.let { showResult(it) }
        }
    }

    fun searchStep(delta: Int) {
        val search = state.search ?: return
        if (search.results.isEmpty()) return
        val index = (search.index + delta).mod(search.results.size)
        state = state.copy(search = search.copy(index = index))
        showResult(search.results[index])
    }

    private fun showResult(pos: CellPos) {
        val sheet = state.sheet ?: return
        setSelection(Selection.cell(sheet, pos.row, pos.col), reveal = true)
    }

    // ---- Saving ---------------------------------------------------------------------------

    fun save() {
        commitDraft()
        val doc = state.doc ?: return
        if (doc.uri == null || !doc.canWrite) {
            requestSaveAs()
        } else {
            writeTo(doc.uri, newLocation = false)
        }
    }

    fun saveAs() {
        commitDraft()
        pendingAfterSave = null
        requestSaveAs()
    }

    private fun requestSaveAs() {
        val doc = state.doc ?: return
        val name = suggestedName(doc)
        val mime = if (doc.format == SpreadsheetFormat.XLSX && name.endsWith(".xlsm", ignoreCase = true)) {
            "application/vnd.ms-excel.sheet.macroenabled.12"
        } else {
            doc.format.mimeType
        }
        events.trySend(EditorEvent.SaveAs(name, mime))
    }

    fun onSaveAsResult(uri: Uri?) {
        if (uri == null) {
            pendingAfterSave = null
            return
        }
        writeTo(uri, newLocation = true)
    }

    private fun writeTo(uri: Uri, newLocation: Boolean) {
        val doc = document ?: return
        launchTracked {
            val busyJob = launch {
                delay(BUSY_DELAY_MS)
                state = state.copy(busy = true)
            }
            val result = withContext(worker) {
                runCatching {
                    files.write(uri) { doc.write(it) }
                    doc.markSaved()
                    doc.publish()
                }
            }
            busyJob.cancel()
            state = state.copy(busy = false)
            if (document !== doc) return@launchTracked
            result.onSuccess { published ->
                if (newLocation) {
                    val info = withContext(Dispatchers.IO) {
                        files.takePermission(uri)
                        files.info(uri)
                    }
                    val name = info.name ?: state.doc?.name.orEmpty()
                    state.doc?.uri?.toString()?.let { old -> if (old != uri.toString()) releaseIfNotRecent(old) }
                    state = state.copy(doc = state.doc?.copy(uri = uri, name = name, canWrite = info.canWrite))
                    if (files.hasPersistedPermission(uri)) addRecent(uri, name)
                    message(str(R.string.msg_saved_as, name))
                } else {
                    message(str(R.string.msg_saved))
                }
                applyPublished(published, null, reveal = false)
                pendingAfterSave?.let {
                    pendingAfterSave = null
                    run(it)
                }
            }.onFailure { e ->
                pendingAfterSave = null
                message(str(R.string.msg_save_failed, describe(e)))
            }
        }
    }

    private fun releaseIfNotRecent(uri: String) {
        if (recentFiles.value.none { it.uri == uri }) files.releasePermission(uri.toUri())
    }

    fun exportCsv() {
        commitDraft()
        val doc = state.doc ?: return
        val sheet = doc.sheets.getOrNull(doc.activeSheet).orEmpty()
        events.trySend(EditorEvent.ExportCsv(baseName(doc.name) + " - " + sheet + ".csv"))
    }

    fun onExportCsvResult(uri: Uri?) {
        val doc = document ?: return
        uri ?: return
        launchTracked {
            val result = withContext(worker) { runCatching { files.write(uri) { doc.exportCsv(it) } } }
            result.onSuccess { message(str(R.string.msg_exported)) }
                .onFailure { message(str(R.string.msg_save_failed, describe(it))) }
        }
    }

    private fun suggestedName(doc: DocInfo): String {
        val extension = doc.name.substringAfterLast('.', "").lowercase()
        val keep = when (doc.format) {
            SpreadsheetFormat.XLS -> extension == "xls"
            SpreadsheetFormat.XLSX -> extension == "xlsx" || extension == "xlsm" || extension == "xltx"
        }
        return if (keep) doc.name else baseName(doc.name) + "." + doc.format.extension
    }

    private fun baseName(name: String): String =
        name.substringBeforeLast('.').ifBlank { str(R.string.default_document_name) }

    // ---- Plumbing -------------------------------------------------------------------------

    /**
     * Runs [action] on the worker, then shows the result. The action may return a range
     * to select afterwards (paste, undo...).
     */
    private fun perform(
        reveal: Boolean = true,
        onSuccess: (() -> Unit)? = null,
        action: SpreadsheetDocument.() -> CellRange?,
    ) {
        val doc = document ?: return
        launchTracked {
            val busyJob = launch {
                delay(BUSY_DELAY_MS)
                state = state.copy(busy = true)
            }
            val (result, published) = withContext(worker) {
                val outcome = runCatching { doc.action() }
                outcome to runCatching { doc.publish() }.getOrNull()
            }
            busyJob.cancel()
            state = state.copy(busy = false)
            if (document !== doc) return@launchTracked
            if (published != null) applyPublished(published, result.getOrNull(), reveal)
            result.onSuccess { onSuccess?.invoke() }.onFailure { message(describe(it)) }
        }
    }

    private fun applyPublished(p: Published, select: CellRange?, reveal: Boolean) {
        val doc = state.doc ?: return
        // Another sheet is shown when its index changed, or when the active one was deleted
        // (a rename keeps the sheet, its selection and scroll position).
        val sheetChanged = doc.activeSheet != p.active ||
            (state.sheet?.sheetName != p.snapshot.sheetName && doc.sheets.size != p.sheets.size)
        val selection = when {
            select != null -> Selection.range(p.snapshot, select.clampTo(p.snapshot))
            sheetChanged -> sheetSelections[p.active] ?: Selection.cell(p.snapshot, 0, 0)
            else -> revalidate(state.selection, p.snapshot)
        }
        state = state.copy(
            doc = doc.copy(
                modified = p.modified,
                encrypted = p.encrypted,
                sheets = p.sheets,
                activeSheet = p.active,
                canUndo = p.canUndo,
                canRedo = p.canRedo,
            ),
            sheet = p.snapshot,
            selection = selection,
            search = if (sheetChanged) null else state.search,
        )
        if (sheetChanged) {
            grid.reset()
            requestReveal(selection.active)
        } else if (select != null && reveal) {
            requestReveal(selection.active)
        }
        loadCellText()
    }

    private fun CellRange.clampTo(sheet: SheetSnapshot): CellRange = CellRange(
        firstRow.coerceAtMost(sheet.maxRows - 1),
        firstCol.coerceAtMost(sheet.maxColumns - 1),
        lastRow.coerceAtMost(sheet.maxRows - 1),
        lastCol.coerceAtMost(sheet.maxColumns - 1),
    )

    private fun revalidate(selection: Selection, sheet: SheetSnapshot): Selection = when (selection.mode) {
        Selection.Mode.CELLS -> Selection.extend(sheet, Selection.cell(sheet, selection.anchor.row, selection.anchor.col), selection.focus)
        Selection.Mode.ROWS -> Selection.rows(sheet, selection.anchor.row, selection.focus.row)
        Selection.Mode.COLUMNS -> Selection.columns(sheet, selection.anchor.col, selection.focus.col)
        Selection.Mode.ALL -> Selection.all(sheet)
    }

    /** Coroutines still running for the document; tests wait for zero. */
    private var running = 0

    @get:VisibleForTesting
    internal val isIdle: Boolean get() = running == 0

    private fun launchTracked(block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
        running++
        try {
            block()
        } finally {
            running--
        }
    }

    private fun message(text: String) {
        events.trySend(EditorEvent.Message(text))
    }

    private fun str(@StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    private fun plural(@PluralsRes id: Int, count: Int): String =
        getApplication<Application>().resources.getQuantityString(id, count, count)

    private fun describe(e: Throwable): String = when (e) {
        is EditException -> when (e.reason) {
            EditException.Reason.INVALID_FORMULA -> str(R.string.err_invalid_formula, e.message.orEmpty())
            EditException.Reason.TEXT_TOO_LONG -> str(R.string.err_text_too_long)
            EditException.Reason.ARRAY_FORMULA -> str(R.string.err_array_formula)
            EditException.Reason.TOO_MANY_STYLES -> str(R.string.err_too_many_styles)
            EditException.Reason.OUT_OF_GRID -> str(R.string.err_out_of_grid)
            EditException.Reason.INVALID_SHEET_NAME -> str(R.string.err_invalid_sheet_name)
            EditException.Reason.DUPLICATE_SHEET_NAME -> str(R.string.err_duplicate_sheet_name)
            EditException.Reason.LAST_SHEET -> str(R.string.err_last_sheet)
            EditException.Reason.NOTHING_TO_PASTE -> str(R.string.err_nothing_to_paste)
            EditException.Reason.TOO_LARGE -> str(R.string.err_too_large)
            EditException.Reason.FAILED -> str(R.string.err_failed, e.message.orEmpty())
        }
        is UnsupportedFileException -> when (e.reason) {
            UnsupportedFileException.Reason.XLSB -> str(R.string.err_xlsb)
            UnsupportedFileException.Reason.ODS -> str(R.string.err_ods)
            UnsupportedFileException.Reason.STRICT_OOXML -> str(R.string.err_strict_ooxml)
            UnsupportedFileException.Reason.OLD_EXCEL -> str(R.string.err_old_excel)
            UnsupportedFileException.Reason.HTML -> str(R.string.err_html)
            UnsupportedFileException.Reason.XML_2003 -> str(R.string.err_xml_2003)
            UnsupportedFileException.Reason.NOT_A_SPREADSHEET -> str(R.string.err_not_spreadsheet)
            UnsupportedFileException.Reason.DAMAGED -> str(R.string.err_damaged)
        }
        is OutOfMemoryError -> str(R.string.err_out_of_memory)
        is SecurityException -> str(R.string.err_access_denied)
        is FileNotFoundException -> str(R.string.err_not_found)
        is IOException -> str(R.string.err_io, e.message ?: e.javaClass.simpleName)
        else -> str(R.string.err_unexpected, e.message ?: e.javaClass.simpleName)
    }

    override fun onCleared() {
        executor.shutdown()
    }

    private companion object {
        const val WORKER_STACK_SIZE = 16L * 1024 * 1024
        const val BUSY_DELAY_MS = 250L
        const val SEARCH_DEBOUNCE_MS = 200L
        const val MAX_CLIPBOARD_CHARS = 500_000
    }
}
