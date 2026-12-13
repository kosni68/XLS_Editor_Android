package io.github.kosni68.xlseditor

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import io.github.kosni68.xlseditor.core.SpreadsheetDocument
import io.github.kosni68.xlseditor.core.SpreadsheetFormat
import io.github.kosni68.xlseditor.core.StylePatch
import io.github.kosni68.xlseditor.editor.EditorViewModel
import io.github.kosni68.xlseditor.editor.PendingAction
import io.github.kosni68.xlseditor.editor.Selection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr-rFR")
class EditorViewModelTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun newViewModel(format: SpreadsheetFormat = SpreadsheetFormat.XLSX): EditorViewModel {
        Locale.setDefault(Locale.FRANCE)
        val vm = EditorViewModel(app)
        vm.newDocument(format)
        awaitUntil { vm.state.doc != null }
        vm.settle()
        return vm
    }

    private fun EditorViewModel.type(row: Int, col: Int, text: String) {
        selectCell(row, col)
        settle()
        updateDraft(TextFieldValue(text))
        commitDraft()
        settle()
    }

    private fun EditorViewModel.text(row: Int, col: Int): String? = state.sheet?.cell(row, col)?.text

    @Test
    fun typingValuesAndFormulasUpdatesTheGrid() {
        val vm = newViewModel()
        vm.type(0, 0, "Prix")
        vm.type(1, 0, "12,5")
        vm.type(2, 0, "=SOMME(A2;A2)*2")
        assertEquals("Prix", vm.text(0, 0))
        assertEquals("12,5", vm.text(1, 0))
        assertEquals("50", vm.text(2, 0))
        assertTrue(vm.state.doc!!.modified)

        // The formula bar shows the formula of the active cell.
        vm.selectCell(2, 0)
        vm.settle()
        assertEquals("=SUM(A2,A2)*2", vm.state.cellText)

        // Changing the input recomputes the formula.
        vm.type(1, 0, "1")
        assertEquals("4", vm.text(2, 0))

        vm.undo()
        vm.settle()
        assertEquals("12,5", vm.text(1, 0))
        assertEquals("50", vm.text(2, 0))
        vm.redo()
        vm.settle()
        assertEquals("4", vm.text(2, 0))
    }

    @Test
    fun enterMovesDownAndUnchangedTextIsNotWritten() {
        val vm = newViewModel()
        vm.selectCell(0, 0)
        vm.settle()
        vm.updateDraft(TextFieldValue("a"))
        vm.commitDraft(moveRows = 1)
        vm.settle()
        assertEquals(1, vm.state.selection.active.row)

        // Focusing the formula bar on a cell and leaving it unchanged does not modify the file.
        val vm2 = newViewModel()
        vm2.selectCell(3, 3)
        vm2.settle()
        vm2.updateDraft(TextFieldValue(""))
        vm2.commitDraft()
        vm2.settle()
        assertFalse(vm2.state.doc!!.modified)
    }

    @Test
    fun stylesApplyToTheSelection() {
        val vm = newViewModel()
        vm.type(0, 0, "x")
        vm.extendSelection(1, 1)
        vm.applyStyle(StylePatch.Bold(true))
        vm.settle()
        assertTrue(vm.state.sheet!!.styleAt(0, 0).bold)
        assertTrue(vm.state.sheet!!.styleAt(1, 1).bold)
        assertTrue(vm.state.activeStyle.bold)
    }

    @Test
    fun copyPasteKeepsFormulasRelative() {
        val vm = newViewModel()
        vm.type(0, 0, "2")
        vm.type(0, 1, "=A1*10")
        vm.selectCell(0, 1)
        vm.copy()
        vm.settle()
        vm.type(1, 0, "3")
        vm.selectCell(1, 1)
        vm.paste()
        vm.settle()
        assertEquals("30", vm.text(1, 1))
        vm.selectCell(1, 1)
        vm.settle()
        assertEquals("=A2*10", vm.state.cellText)
    }

    @Test
    fun pastesTextFromOtherApps() {
        val vm = newViewModel()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("x", "Nom\tÂge\nAlice\t31\nBob\t27"))
        vm.selectCell(4, 2)
        vm.paste()
        vm.settle()
        assertEquals("Alice", vm.text(5, 2))
        assertEquals("27", vm.text(6, 3))
        assertEquals("C5:D7", vm.state.selection.range.toString())
    }

    @Test
    fun saveAsThenReopen() {
        val vm = newViewModel()
        vm.type(0, 0, "Bonjour")
        vm.type(0, 1, "=LEN(A1)")
        val target = temp.newFile("copie.xlsx")
        vm.saveAs()
        vm.onSaveAsResult(Uri.fromFile(target))
        vm.settle()
        assertFalse(vm.state.doc!!.modified)
        assertEquals("copie.xlsx", vm.state.doc!!.name)

        val reopened = target.inputStream().use { SpreadsheetDocument.open(it, locale = Locale.FRANCE) }.snapshot()
        assertEquals("Bonjour", reopened.cell(0, 0)?.text)
        assertEquals("7", reopened.cell(0, 1)?.text)
    }

    @Test
    fun opensAFileWithSheetsAndMergedCells() {
        val file = sampleWorkbook(temp.root)
        Locale.setDefault(Locale.FRANCE)
        val vm = EditorViewModel(app)
        vm.open(Uri.fromFile(file))
        vm.settle()
        val doc = vm.state.doc!!
        assertEquals(listOf("Budget", "Notes"), doc.sheets)
        assertEquals("Budget 2026.xlsx", doc.name)
        assertEquals("850,00 €", vm.text(3, 1))
        assertEquals("10,3%", vm.text(4, 3))

        // Tapping inside the merged title selects the whole region.
        vm.selectCell(0, 2)
        assertEquals("A1:D1", vm.state.selection.range.toString())
        assertEquals("A1", vm.state.selection.active.toString())

        vm.selectSheet(1)
        vm.settle()
        assertEquals(1, vm.state.doc!!.activeSheet)
        assertEquals("Notes", vm.state.sheet!!.sheetName)
    }

    @Test
    fun closingAModifiedDocumentAsksFirst() {
        val vm = newViewModel()
        vm.type(0, 0, "x")
        vm.requestClose()
        assertEquals(PendingAction.Close, vm.state.unsaved)
        assertNotNull(vm.state.doc)
        vm.onUnsavedCancel()
        assertNull(vm.state.unsaved)
        vm.requestClose()
        vm.onUnsavedDiscard()
        vm.settle()
        assertNull(vm.state.doc)
    }

    @Test
    fun closingWhileTypingKeepsTheText() {
        val vm = newViewModel()
        vm.selectCell(0, 0)
        vm.settle()
        vm.updateDraft(TextFieldValue("pas perdu"))
        vm.requestClose()
        vm.settle()
        assertEquals(PendingAction.Close, vm.state.unsaved)
        assertEquals("pas perdu", vm.text(0, 0))
    }

    @Test
    fun rowsAndSheetsCanBeAddedAndDeleted() {
        val vm = newViewModel(SpreadsheetFormat.XLS)
        vm.type(0, 0, "haut")
        vm.type(1, 0, "bas")
        vm.selectCell(1, 0)
        vm.insertRows(below = false)
        vm.settle()
        assertEquals("bas", vm.text(2, 0))
        vm.selectRows(2, 2)
        assertEquals(Selection.Mode.ROWS, vm.state.selection.mode)
        vm.requestDeleteRows()
        vm.confirm()
        vm.settle()
        assertNull(vm.text(2, 0))

        vm.addSheet()
        vm.settle()
        assertEquals(listOf("Feuil1", "Feuil2"), vm.state.doc!!.sheets)
        assertEquals(1, vm.state.doc!!.activeSheet)
        vm.renameSheet(1, "Résumé")
        vm.settle()
        assertEquals("Résumé", vm.state.doc!!.sheets[1])
        vm.requestDeleteSheet(1)
        vm.confirm()
        vm.settle()
        assertEquals(listOf("Feuil1"), vm.state.doc!!.sheets)
    }

    @Test
    fun searchSelectsMatches() {
        val vm = newViewModel()
        vm.type(0, 0, "pomme")
        vm.type(5, 2, "Pommes de terre")
        vm.openSearch()
        vm.search("POMME")
        vm.settle()
        assertEquals(2, vm.state.search!!.results.size)
        assertEquals("A1", vm.state.selection.active.toString())
        vm.searchStep(1)
        assertEquals("C6", vm.state.selection.active.toString())
        assertTrue(vm.goTo("B3:C4"))
        assertEquals("B3:C4", vm.state.selection.range.toString())
        assertFalse(vm.goTo("ZZZZ1"))
    }
}
