package io.github.kosni68.xlseditor.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import io.github.kosni68.xlseditor.R
import io.github.kosni68.xlseditor.data.RecentFile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recent: List<RecentFile>,
    opening: String?,
    snackbar: SnackbarHostState,
    onOpen: () -> Unit,
    onNewXlsx: () -> Unit,
    onNewXls: () -> Unit,
    onOpenRecent: (RecentFile) -> Unit,
    onRemoveRecent: (RecentFile) -> Unit,
    onClearRecent: () -> Unit,
) {
    var about by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    TextButton(onClick = { about = true }) { Text(stringResource(R.string.about)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item {
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                            Icon(painterResource(R.drawable.ic_folder_open), null)
                            Spacer(Modifier.size(12.dp))
                            Text(stringResource(R.string.home_open), style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            stringResource(R.string.home_open_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                        OutlinedButton(onClick = onNewXlsx, modifier = Modifier.fillMaxWidth()) {
                            Icon(painterResource(R.drawable.ic_note_add), null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.home_new_xlsx))
                        }
                        OutlinedButton(onClick = onNewXls, modifier = Modifier.fillMaxWidth()) {
                            Icon(painterResource(R.drawable.ic_note_add), null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.home_new_xls))
                        }
                    }
                }
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp, top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.home_recent),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (recent.isNotEmpty()) {
                            TextButton(onClick = onClearRecent) { Text(stringResource(R.string.home_recent_clear)) }
                        }
                    }
                }
                if (recent.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.home_recent_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(recent, key = { it.uri }) { file ->
                    RecentItem(file, onClick = { onOpenRecent(file) }, onRemove = { onRemoveRecent(file) })
                    HorizontalDivider(Modifier.padding(start = 72.dp))
                }
            }

            if (opening != null) {
                Surface(color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f), modifier = Modifier.fillMaxSize()) {
                    Box(contentAlignment = Alignment.Center) {
                        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp, shadowElevation = 6.dp) {
                            Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(32.dp))
                                Spacer(Modifier.size(16.dp))
                                Text(
                                    stringResource(R.string.home_opening, opening),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 240.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (about) AboutDialog(onDismiss = { about = false })
}

@Composable
private fun RecentItem(file: RecentFile, onClick: () -> Unit, onRemove: () -> Unit) {
    ListItem(
        headlineContent = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                DateUtils.getRelativeTimeSpanString(file.openedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
            )
        },
        leadingContent = {
            Icon(painterResource(R.drawable.ic_description), null, tint = MaterialTheme.colorScheme.primary)
        },
        trailingContent = {
            IconButton(onClick = onRemove) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.home_recent_remove))
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val version = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_table), null) },
        title = { Text(stringResource(R.string.app_name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.about_version, version), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.about_text))
                Text(stringResource(R.string.about_licenses), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.about_licenses_text), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}
