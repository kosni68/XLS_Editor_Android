package io.github.kosni68.xlseditor.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kosni68.xlseditor.R

/** Sheet tabs: tap to show a sheet, long press for rename, move and delete. */
@Composable
fun SheetTabs(
    sheets: List<String>,
    active: Int,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onRename: (index: Int, name: String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDelete: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuFor by rememberSaveable { mutableStateOf<Int?>(null) }
    var renaming by rememberSaveable { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(active, sheets.size) {
        if (active in sheets.indices) listState.animateScrollToItem(active)
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onAdd) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add_sheet))
            }
            LazyRow(state = listState, modifier = Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(sheets) { index, name ->
                    Box {
                        SheetTab(
                            name = name,
                            selected = index == active,
                            onClick = { onSelect(index) },
                            onLongClick = { menuFor = index },
                        )
                        DropdownMenu(expanded = menuFor == index, onDismissRequest = { menuFor = null }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.rename_sheet)) },
                                onClick = {
                                    menuFor = null
                                    renaming = index
                                },
                            )
                            if (index > 0) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.move_sheet_left)) },
                                    onClick = {
                                        menuFor = null
                                        onMove(index, index - 1)
                                    },
                                )
                            }
                            if (index < sheets.size - 1) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.move_sheet_right)) },
                                    onClick = {
                                        menuFor = null
                                        onMove(index, index + 1)
                                    },
                                )
                            }
                            if (sheets.size > 1) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.delete_sheet), color = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        menuFor = null
                                        onDelete(index)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { index ->
        val current = sheets.getOrNull(index)
        if (current == null) {
            renaming = null
        } else {
            TextInputDialog(
                title = stringResource(R.string.rename_sheet),
                label = stringResource(R.string.sheet_name),
                initial = current,
                onConfirm = {
                    renaming = null
                    onRename(index, it)
                },
                onDismiss = { renaming = null },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SheetTab(name: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Surface(
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .padding(horizontal = 2.dp, vertical = 6.dp)
            .semantics { this.selected = selected }
            .combinedClickable(
                role = Role.Tab,
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            ),
    ) {
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 180.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
