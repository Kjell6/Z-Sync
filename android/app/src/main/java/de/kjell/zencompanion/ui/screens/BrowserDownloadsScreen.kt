package de.kjell.zencompanion.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserDownloadHistory
import de.kjell.zencompanion.data.BrowserDownloadRecord
import de.kjell.zencompanion.data.DownloadOutcome
import de.kjell.zencompanion.ui.browser.DownloadFailure
import de.kjell.zencompanion.ui.browser.BrowserDownloadCentre
import de.kjell.zencompanion.ui.browser.DownloadState
import de.kjell.zencompanion.ui.browser.DownloadTask
import de.kjell.zencompanion.ui.browser.downloadPercent
import de.kjell.zencompanion.ui.browser.typeForName
import de.kjell.zencompanion.ui.sheets.SheetContentTopSpacing
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.liftRim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The browser's downloads: the files still arriving, then the ones that came
 * and the ones that did not. A saved file opens with the app that owns its
 * type; a file that is gone, or one that never arrived, goes back to its page.
 */
@Composable
internal fun BrowserDownloadsScreen(
    /** Opens a record's page when there is no file to open. */
    onOpenPage: (String) -> Unit,
    onClose: () -> Unit,
) {
    val zen = LocalZenColors.current
    val context = LocalContext.current
    val records by BrowserDownloadHistory.records.collectAsState()
    val tasks by BrowserDownloadCentre.tasks.collectAsState()
    val active = remember(tasks) {
        tasks.filter { it.state == DownloadState.Downloading || it.state == DownloadState.ChoosingLocation }
    }
    var confirmingClear by remember { mutableStateOf(false) }
    /** Whether the system can still open a saved file; null until it is asked. */
    var openable by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    // Asking the system about each document may open its provider, which can
    // be slow: never on the main thread, and again whenever the list changes.
    LaunchedEffect(records) {
        openable = withContext(Dispatchers.IO) {
            records.filter { it.outcome == DownloadOutcome.SAVED }
                .associate { it.id to it.isOpenable(context) }
        }
    }

    ZenSheet(onDismiss = onClose, skipPartiallyExpanded = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(zen.background),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = SheetContentTopSpacing, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.downloads_title),
                    style = ZenType.rounded(20, FontWeight.SemiBold),
                    color = zen.ink,
                    modifier = Modifier.weight(1f),
                )
                if (records.isNotEmpty()) {
                    TextButton(
                        onClick = { confirmingClear = true },
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(
                            text = stringResource(R.string.downloads_clear),
                            style = ZenType.rounded(14, FontWeight.Medium),
                            color = zen.ink.copy(alpha = 0.7f),
                        )
                    }
                }
                IconButton(
                    onClick = onClose,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.common_done),
                        tint = zen.ink,
                    )
                }
            }

            if (active.isEmpty() && records.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.downloads_empty),
                            style = ZenType.rounded(15, FontWeight.Medium),
                            color = zen.ink.copy(alpha = 0.55f),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.downloads_empty_message),
                            style = ZenType.rounded(13, FontWeight.Normal),
                            color = zen.ink.copy(alpha = 0.4f),
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 32.dp),
                ) {
                    if (active.isNotEmpty()) {
                        item(key = ACTIVE_KEY) {
                            ZenListGroup {
                                active.forEach { task -> ActiveDownloadRow(task) }
                            }
                        }
                        item(key = ACTIVE_GAP_KEY) {
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    itemsIndexed(records, key = { _, record -> record.id }) { index, record ->
                        RecordRow(
                            record = record,
                            openable = openable[record.id],
                            first = index == 0,
                            last = index == records.lastIndex,
                            onOpen = {
                                val hasFile = record.outcome == DownloadOutcome.SAVED &&
                                    record.documentUri != null &&
                                    openable[record.id] != false
                                if (hasFile) {
                                    context.openDownload(record)
                                } else {
                                    record.pageUrl?.let(onOpenPage)
                                }
                            },
                            onDelete = { BrowserDownloadHistory.remove(context, record.id) },
                        )
                    }
                }
            }
        }
    }

    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text(stringResource(R.string.downloads_clear_title)) },
            text = { Text(stringResource(R.string.downloads_clear_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingClear = false
                        BrowserDownloadHistory.clear(context)
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.downloads_clear_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingClear = false }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

/** Keys no record id can equal, so the rows keep their own swipe state. */
private const val ACTIVE_KEY = "downloads-active"
private const val ACTIVE_GAP_KEY = "downloads-active-gap"

/** One file still arriving, or one waiting for the save screen. */
@Composable
private fun ActiveDownloadRow(task: DownloadTask) {
    val percent = downloadPercent(task.fraction)
    val supporting = when {
        task.state == DownloadState.ChoosingLocation -> stringResource(R.string.downloads_waiting_for_folder)
        percent != null -> stringResource(R.string.browser_download_percent, percent)
        else -> stringResource(R.string.downloads_downloading)
    }
    ZenListItem(
        headline = task.name,
        supportingText = supporting,
        singleLine = true,
        leadingContent = { Icon(Icons.Outlined.Download, contentDescription = null) },
        trailingContent = {
            IconButton(
                onClick = { BrowserDownloadCentre.cancel(task.id) },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.browser_download_cancel),
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    )
}

/**
 * One finished download. The card's own round corners sit on the first and
 * last row, so separate items still read as one card.
 */
@Composable
private fun RecordRow(
    record: BrowserDownloadRecord,
    openable: Boolean?,
    first: Boolean,
    last: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val zen = LocalZenColors.current
    val shape = RoundedCornerShape(
        topStart = if (first) 16.dp else 0.dp,
        topEnd = if (first) 16.dp else 0.dp,
        bottomStart = if (last) 16.dp else 0.dp,
        bottomEnd = if (last) 16.dp else 0.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(zen.lift)
            .liftRim(shape),
    ) {
        DownloadRow(record = record, openable = openable, onOpen = onOpen, onDelete = onDelete)
    }
}

/** One download, swiped away to leave the list; the file itself stays. */
@Composable
private fun DownloadRow(
    record: BrowserDownloadRecord,
    openable: Boolean?,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val zen = LocalZenColors.current
    val context = LocalContext.current
    val deleteLabel = stringResource(R.string.downloads_delete)
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                true
            } else {
                false
            }
        },
    )
    val size = if (record.bytes >= 0) Formatter.formatShortFileSize(context, record.bytes) else null
    val date = DateUtils.getRelativeTimeSpanString(record.finishedAt).toString()
    val state = when {
        record.outcome == DownloadOutcome.FAILED -> {
            val reason = DownloadFailure.entries.firstOrNull { it.name == record.failure }
            stringResource(R.string.downloads_failed) + " · " + downloadFailureText(reason)
        }
        record.outcome == DownloadOutcome.CANCELLED -> stringResource(R.string.downloads_cancelled)
        openable == false -> stringResource(R.string.downloads_not_found)
        else -> null
    }
    val supporting = listOfNotNull(record.host, size, date, state).joinToString(" · ")

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.error),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.padding(end = 24.dp),
                )
            }
        },
    ) {
        ZenListItem(
            headline = record.fileName,
            supportingText = supporting,
            singleLine = true,
            onClick = onOpen,
            modifier = Modifier
                // The card's own fill, opaque: `lift` alone is translucent, so
                // the swipe background would show through the row at rest.
                .background(zen.background)
                .background(zen.lift)
                // A swipe alone would leave screen readers no way to delete.
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(deleteLabel) {
                            onDelete()
                            true
                        },
                    )
                },
            leadingContent = {
                Icon(
                    imageVector = when (record.outcome) {
                        DownloadOutcome.SAVED -> Icons.Outlined.Download
                        DownloadOutcome.FAILED -> Icons.Outlined.Warning
                        DownloadOutcome.CANCELLED -> Icons.Outlined.Cancel
                    },
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            },
        )
    }
}

/** Whether the system still holds a readable document for this record. */
private fun BrowserDownloadRecord.isOpenable(context: Context): Boolean {
    val uri = documentUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return false
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            .isNullOrEmpty()
            .not()
    }.getOrDefault(false)
}

/** Hands a saved file to the app that owns its type. */
private fun Context.openDownload(record: BrowserDownloadRecord) {
    val uri = record.documentUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, typeForName(record.fileName))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(intent)
    } catch (_: SecurityException) {
        // The file's access went with it: the provider no longer lets it open.
        Toast.makeText(this, R.string.browser_download_no_app, Toast.LENGTH_SHORT).show()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.browser_download_no_app, Toast.LENGTH_SHORT).show()
    }
}
