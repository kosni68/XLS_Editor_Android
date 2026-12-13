package io.github.kosni68.xlseditor

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The main flow through the real activity: new workbook, type a value, undo, close. */
@RunWith(AndroidJUnit4::class)
class EditorUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun text(id: Int): String = compose.activity.getString(id)

    @Test
    fun createTypeUndoAndClose() {
        compose.onNodeWithText(text(R.string.home_new_xlsx)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.formula_bar))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(text(R.string.undo)).assertIsNotEnabled()

        compose.onNodeWithContentDescription(text(R.string.formula_bar)).performTextInput("42")
        compose.onNodeWithContentDescription(text(R.string.commit_edit)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.undo)) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(text(R.string.undo)).assertIsEnabled().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.redo)) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }

        // The undo leaves the document modified: closing asks what to do with the changes.
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
        compose.onNodeWithText(text(R.string.unsaved_discard)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText(text(R.string.home_open))).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
