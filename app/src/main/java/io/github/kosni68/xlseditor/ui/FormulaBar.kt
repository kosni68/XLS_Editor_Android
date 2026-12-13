package io.github.kosni68.xlseditor.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kosni68.xlseditor.R

/**
 * Reference of the selection and content of its active cell; typing here edits the cell.
 * Done (or Enter on a keyboard) writes the cell and moves down, Tab moves right.
 */
@Composable
fun FormulaBar(
    reference: String,
    value: TextFieldValue,
    editing: Boolean,
    onValueChange: (TextFieldValue) -> Unit,
    onCommit: (moveRows: Int, moveCols: Int) -> Unit,
    onCancel: () -> Unit,
    onReferenceClick: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(R.string.formula_bar)
    Surface(color = colors.surfaceContainerLow, modifier = modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = 6.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onReferenceClick,
                shape = MaterialTheme.shapes.small,
                color = colors.surfaceContainerHighest,
                modifier = Modifier.widthIn(min = 64.dp, max = 132.dp),
            ) {
                Text(
                    reference,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            Icon(
                painterResource(R.drawable.ic_functions),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .size(18.dp),
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChange(it.isFocused) }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isAltPressed -> {
                                onCommit(if (event.isShiftPressed) -1 else 1, 0)
                                true
                            }
                            event.key == Key.Tab -> {
                                onCommit(0, if (event.isShiftPressed) -1 else 1)
                                true
                            }
                            event.key == Key.Escape && editing -> {
                                onCancel()
                                true
                            }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = description },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onCommit(1, 0) }),
            )
            if (editing) {
                IconButton(onClick = onCancel) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel_edit))
                }
                IconButton(onClick = { onCommit(0, 0) }) {
                    Icon(painterResource(R.drawable.ic_check), stringResource(R.string.commit_edit), tint = colors.primary)
                }
            }
        }
    }
}
