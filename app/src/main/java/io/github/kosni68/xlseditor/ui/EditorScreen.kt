package io.github.kosni68.xlseditor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kosni68.xlseditor.R
import io.github.kosni68.xlseditor.core.CellPos
import io.github.kosni68.xlseditor.core.SpreadsheetFormat
import io.github.kosni68.xlseditor.core.StylePatch
import io.github.kosni68.xlseditor.core.columnName
import io.github.kosni68.xlseditor.editor.DocInfo
import io.github.kosni68.xlseditor.editor.EditorViewModel
import io.github.kosni68.xlseditor.editor.SearchState
import io.github.kosni68.xlseditor.editor.Selection
import io.github.kosni68.xlseditor.ui.grid.GridHit
import io.github.kosni68.xlseditor.ui.grid.SpreadsheetGrid

@Composable
fun EditorScreen(vm: EditorViewModel, snackbar: SnackbarHostState) {
    val state = vm.state
    val doc = state.doc ?: return
    val sheet = state.sheet ?: return
    val draft = vm.draft
    val editorFocus = remember { FocusRequester() }
    val gridFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var editorFocused by remember { mutableStateOf(false) }
    var goToOpen by rememberSaveable { mutableStateOf(false) }

    BackHandler {
        when {
            draft != null -> vm.cancelEditing()
            state.search != null -> vm.closeSearch()
            else -> vm.requestClose()
        }
    }
    LaunchedEffect(state.focusEditor) {
        // Not after a rotation when nothing is being typed.
        if (state.focusEditor > 0 && vm.draft != null) {
            editorFocus.requestFocus()
            keyboard?.show()
        }
    }

    val actions = remember(vm) { ViewModelToolbarActions(vm) }

    Scaffold(
        topBar = {
            val search = state.search
            if (search != null) {
                SearchBar(search, onQuery = vm::search, onStep = vm::searchStep, onClose = vm::closeSearch)
            } else {
                EditorTopBar(
                    doc = doc,
                    canUndo = doc.canUndo || draft != null,
                    onBack = vm::requestClose,
                    onUndo = vm::undo,
                    onRedo = vm::redo,
                    onSave = vm::save,
                    onSearch = vm::openSearch,
                    onGoTo = { goToOpen = true },
                    onSaveAs = vm::saveAs,
                    onExportCsv = vm::exportCsv,
                    onAddSheet = vm::addSheet,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            Box(Modifier.fillMaxWidth().height(3.dp)) {
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            val shownText = remember(state.cellText, state.cellTextFor, state.selection.active) {
                val text = if (state.cellTextFor == state.selection.active) state.cellText else ""
                TextFieldValue(text, TextRange(text.length))
            }
            FormulaBar(
                reference = reference(state.selection),
                value = draft ?: shownText,
                editing = draft != null,
                onValueChange = vm::updateDraft,
                onCommit = { rows, cols -> vm.commitDraft(rows, cols) },
                onCancel = vm::cancelEditing,
                onReferenceClick = { goToOpen = true },
                onFocusChange = { editorFocused = it },
                focusRequester = editorFocus,
            )
            HorizontalDivider()
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusRequester(gridFocus)
                    .onKeyEvent { handleGridKey(it, vm) }
                    .focusable(),
            ) {
                SpreadsheetGrid(
                    sheet = sheet,
                    selection = state.selection,
                    state = vm.grid,
                    highlight = state.search?.let { it.results.getOrNull(it.index) },
                    onTap = { hit ->
                        gridFocus.requestFocus()
                        when (hit) {
                            is GridHit.Cell -> vm.selectCell(hit.row, hit.col)
                            is GridHit.ColumnHeader -> vm.selectColumns(hit.col, hit.col)
                            is GridHit.RowHeader -> vm.selectRows(hit.row, hit.row)
                            GridHit.Corner -> vm.selectAll()
                        }
                    },
                    onDoubleTap = { hit ->
                        when (hit) {
                            is GridHit.Cell -> {
                                vm.selectCell(hit.row, hit.col)
                                vm.startEditing()
                            }
                            GridHit.Corner -> vm.grid.resetZoom()
                            else -> Unit
                        }
                    },
                    onLongPress = { hit ->
                        gridFocus.requestFocus()
                        when (hit) {
                            is GridHit.Cell -> vm.selectCell(hit.row, hit.col)
                            is GridHit.ColumnHeader -> vm.selectColumns(hit.col, hit.col)
                            is GridHit.RowHeader -> vm.selectRows(hit.row, hit.row)
                            GridHit.Corner -> Unit
                        }
                    },
                    onDragTo = { pos: CellPos -> vm.extendSelection(pos.row, pos.col) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // While typing, the keyboard needs the room: the toolbar and tabs come back after.
            if (!editorFocused) {
                HorizontalDivider()
                FormatToolbar(style = state.activeStyle, selection = state.selection, actions = actions)
                SheetTabs(
                    sheets = doc.sheets,
                    active = doc.activeSheet,
                    onSelect = vm::selectSheet,
                    onAdd = vm::addSheet,
                    onRename = vm::renameSheet,
                    onMove = vm::moveSheet,
                    onDelete = vm::requestDeleteSheet,
                )
            }
        }
    }

    state.confirm?.let { ConfirmDialog(it, onConfirm = vm::confirm, onDismiss = vm::dismissConfirmation) }
    if (goToOpen) {
        TextInputDialog(
            title = stringResource(R.string.go_to_title),
            label = stringResource(R.string.go_to_label),
            initial = state.selection.active.toString(),
            capitalization = KeyboardCapitalization.Characters,
            onConfirm = {
                if (vm.goTo(it)) {
                    goToOpen = false
                    gridFocus.requestFocus()
                }
            },
            onDismiss = { goToOpen = false },
        )
    }
}

private fun reference(selection: Selection): String = when (selection.mode) {
    // One cell, or one merged region: the reference of its first cell.
    Selection.Mode.CELLS -> if (selection.anchor == selection.focus) selection.active.toString() else selection.range.toString()
    Selection.Mode.ROWS -> "${selection.range.firstRow + 1}:${selection.range.lastRow + 1}"
    Selection.Mode.COLUMNS -> columnName(selection.range.firstCol) + ":" + columnName(selection.range.lastCol)
    Selection.Mode.ALL -> selection.active.toString()
}

private class ViewModelToolbarActions(private val vm: EditorViewModel) : ToolbarActions {
    override fun copy() = vm.copy()
    override fun cut() = vm.copy(cut = true)
    override fun paste() = vm.paste()
    override fun clearContents() = vm.clearContents()
    override fun applyStyle(patch: StylePatch) = vm.applyStyle(patch)
    override fun insertRows(below: Boolean) = vm.insertRows(below)
    override fun deleteRows() = vm.requestDeleteRows()
    override fun insertColumns(right: Boolean) = vm.insertColumns(right)
    override fun deleteColumns() = vm.requestDeleteColumns()
}

/** Hardware keyboard on the grid: arrows, Enter, Tab, Delete, Ctrl shortcuts, typing. */
private fun handleGridKey(event: KeyEvent, vm: EditorViewModel): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val shift = event.isShiftPressed
    if (event.isCtrlPressed || event.isMetaPressed) {
        val style = vm.state.activeStyle
        when (event.key) {
            Key.C -> vm.copy()
            Key.X -> vm.copy(cut = true)
            Key.V -> vm.paste()
            Key.Z -> if (shift) vm.redo() else vm.undo()
            Key.Y -> vm.redo()
            Key.S -> if (shift) vm.saveAs() else vm.save()
            Key.F -> vm.openSearch()
            Key.A -> vm.selectAll()
            Key.B -> vm.applyStyle(StylePatch.Bold(!style.bold))
            Key.I -> vm.applyStyle(StylePatch.Italic(!style.italic))
            Key.U -> vm.applyStyle(StylePatch.Underline(!style.underline))
            Key.Five -> vm.applyStyle(StylePatch.Strikeout(!style.strikeout))
            else -> return false
        }
        return true
    }
    when (event.key) {
        Key.DirectionUp -> vm.moveBy(-1, 0, extend = shift)
        Key.DirectionDown -> vm.moveBy(1, 0, extend = shift)
        Key.DirectionLeft -> vm.moveBy(0, -1, extend = shift)
        Key.DirectionRight -> vm.moveBy(0, 1, extend = shift)
        Key.PageDown -> vm.moveBy(20, 0, extend = shift)
        Key.PageUp -> vm.moveBy(-20, 0, extend = shift)
        Key.Enter, Key.NumPadEnter -> vm.moveBy(if (shift) -1 else 1, 0)
        Key.Tab -> vm.moveBy(0, if (shift) -1 else 1)
        Key.F2 -> vm.startEditing()
        Key.Delete, Key.Backspace -> vm.clearContents()
        else -> {
            val code = event.utf16CodePoint
            if (code < 32 || event.isAltPressed || Character.isISOControl(code)) return false
            vm.startEditing(String(Character.toChars(code)))
        }
    }
    return true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(
    doc: DocInfo,
    canUndo: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onSearch: () -> Unit,
    onGoTo: () -> Unit,
    onSaveAs: () -> Unit,
    onExportCsv: () -> Unit,
    onAddSheet: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) }
        },
        title = {
            Column {
                Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle(doc),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (doc.modified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            IconButton(onClick = onUndo, enabled = canUndo) { Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo)) }
            IconButton(onClick = onRedo, enabled = doc.canRedo) { Icon(painterResource(R.drawable.ic_redo), stringResource(R.string.redo)) }
            IconButton(onClick = onSave) { Icon(painterResource(R.drawable.ic_save), stringResource(R.string.save)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    MenuItem(R.drawable.ic_search, stringResource(R.string.search)) { menu = false; onSearch() }
                    MenuItem(R.drawable.ic_grid_on, stringResource(R.string.go_to)) { menu = false; onGoTo() }
                    HorizontalDivider()
                    val saveAsLabel = if (doc.uri != null && !doc.canWrite) R.string.save_copy else R.string.save_as
                    MenuItem(R.drawable.ic_save, stringResource(saveAsLabel)) { menu = false; onSaveAs() }
                    MenuItem(R.drawable.ic_description, stringResource(R.string.export_csv)) { menu = false; onExportCsv() }
                    HorizontalDivider()
                    MenuItem(R.drawable.ic_add, stringResource(R.string.add_sheet)) { menu = false; onAddSheet() }
                }
            }
        },
    )
}

@Composable
private fun subtitle(doc: DocInfo): String {
    val parts = mutableListOf(
        stringResource(if (doc.format == SpreadsheetFormat.XLS) R.string.format_xls else R.string.format_xlsx) +
            " (." + doc.name.substringAfterLast('.', doc.format.extension).lowercase() + ")",
    )
    if (doc.modified) parts += stringResource(R.string.modified)
    if (doc.uri != null && !doc.canWrite) parts += stringResource(R.string.read_only)
    if (doc.encrypted) parts += stringResource(R.string.encrypted)
    return parts.joinToString(" · ")
}

@Composable
private fun MenuItem(icon: Int, text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(painterResource(icon), null) },
        onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(search: SearchState, onQuery: (String) -> Unit, onStep: (Int) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.search_close)) }
        },
        title = {
            TextField(
                value = search.query,
                onValueChange = onQuery,
                placeholder = { Text(stringResource(R.string.search_hint), maxLines = 1) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onStep(1) }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
            )
        },
        actions = {
            if (search.query.isNotBlank()) {
                Text(
                    if (search.results.isEmpty()) {
                        stringResource(R.string.search_none)
                    } else {
                        stringResource(R.string.search_count, search.index + 1, search.results.size)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { onStep(-1) }, enabled = search.results.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_keyboard_arrow_up), stringResource(R.string.search_previous))
            }
            IconButton(onClick = { onStep(1) }, enabled = search.results.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_keyboard_arrow_down), stringResource(R.string.search_next))
            }
        },
    )
}
