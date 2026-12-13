package io.github.kosni68.xlseditor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import io.github.kosni68.xlseditor.core.CellRange
import io.github.kosni68.xlseditor.editor.EditorViewModel
import io.github.kosni68.xlseditor.ui.XlsEditorApp
import io.github.kosni68.xlseditor.ui.theme.XlsEditorTheme
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/**
 * Renders the real screens on the JVM and writes them to build/screenshots, to look at
 * the result without a device. Also checks that drawing a workbook does not crash.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "fr-rFR-w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun save(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun home() {
        Locale.setDefault(Locale.FRANCE)
        val recents = (app as XlsEditorApplication).recents
        recents.add("content://example/budget", "Budget 2026.xlsx", System.currentTimeMillis() - 3_600_000)
        recents.add("content://example/inventaire", "Inventaire entrepôt.xls", System.currentTimeMillis() - 60_000)
        val vm = EditorViewModel(app)
        compose.setContent { XlsEditorTheme(dynamicColor = false) { XlsEditorApp(vm) } }
        save("home")
        recents.clear()
    }

    @Test
    fun editor() {
        Locale.setDefault(Locale.FRANCE)
        val vm = EditorViewModel(app)
        vm.open(Uri.fromFile(sampleWorkbook(temp.root)))
        vm.settle()
        assertNotNull(vm.state.doc)
        vm.goTo("B4:C6")
        vm.settle()
        compose.setContent { XlsEditorTheme(dynamicColor = false) { XlsEditorApp(vm) } }
        save("editor")

        vm.goTo("D5")
        vm.grid.zoomBy(1.6f, 0f, 0f)
        vm.settle()
        save("editor-zoom")
    }

    @Test
    fun editorDarkWithNewDocument() {
        Locale.setDefault(Locale.FRANCE)
        val vm = EditorViewModel(app)
        vm.newDocument(io.github.kosni68.xlseditor.core.SpreadsheetFormat.XLS)
        vm.settle()
        compose.setContent { XlsEditorTheme(darkTheme = true, dynamicColor = false) { XlsEditorApp(vm) } }
        vm.goTo("A1:C3")
        vm.settle()
        check(vm.state.selection.range == CellRange(0, 0, 2, 2))
        save("editor-dark-new")
    }
}
