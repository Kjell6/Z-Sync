package de.kjell.zencompanion.ui.sheets

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.favicon.FaviconResolver
import de.kjell.zencompanion.sync.SyncedActivityService
import de.kjell.zencompanion.ui.ActivityState
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenEmptyState
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListSectionLabel
import de.kjell.zencompanion.ui.theme.ZenSearchField
import de.kjell.zencompanion.ui.theme.zenLazySegment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.ui.theme.liftBorder
import java.net.URL
import java.util.Date

/**
 * The Zen archive's content: the synced browsing history as a page of the
 * history sheet, with no sheet or title row of its own. Nothing here writes to
 * sync. Card design mirrors the Settings sheet: grouped lists with rounded
 * corners on the paper background, app colors only.
 */
@Composable
internal fun SyncedActivityContent(
    state: ActivityState,
    onLoad: () -> Unit,
    onOpenUrl: (url: String, title: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalZenColors.current

    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { onLoad() }

    Column(
        modifier
            .fillMaxSize()
            .background(colors.grouped),
    ) {
        ZenSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.activity_search_prompt),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        when {
            state.loading -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ZenLoadingIndicator(color = colors.accent)
                Text(
                    stringResource(R.string.activity_connecting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink.copy(alpha = 0.6f),
                )
            }

            state.errorRes != null -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = colors.ink.copy(alpha = 0.35f),
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    stringResource(state.errorRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onLoad, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.spaces_retry))
                }
            }

            else -> ActivityList(
                activity = state.activity,
                query = query.trim(),
                onOpenUrl = onOpenUrl,
            )
        }
    }
}

@Composable
private fun ActivityList(
    activity: SyncedActivityService.Activity?,
    query: String,
    onOpenUrl: (String, String?) -> Unit,
) {
    val history = remember(activity, query) { filterHistory(activity?.history.orEmpty(), query) }
    val colors = LocalZenColors.current

    if (history.isEmpty()) {
        ZenEmptyState(title = stringResource(R.string.activity_empty))
        return
    }

    // One lazy item per row: a 400-entry history only composes what is on
    // screen, each row its own segment of one Material list.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        item { ZenListSectionLabel(stringResource(R.string.activity_section_history)) }
        itemsIndexed(history) { index, entry ->
            Box(Modifier.zenLazySegment(index, history.size)) {
                HistoryRow(entry = entry, onOpenUrl = onOpenUrl)
            }
        }
        item {
            Text(
                stringResource(R.string.activity_history_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun HistoryRow(
    entry: SyncedActivityService.HistoryEntry,
    onOpenUrl: (String, String?) -> Unit,
) {
    ZenListItem(
        headline = entry.title.ifEmpty { entry.url },
        supportingText = historySecondary(entry),
        singleLine = true,
        onClick = { onOpenUrl(entry.url, entry.title.ifEmpty { null }) },
        leadingContent = {
            if (FaviconResolver.isLocalURL(entry.url)) {
                Icon(Icons.Outlined.Settings, contentDescription = null)
            } else {
                Favicon(urlString = entry.url, size = 24.dp)
            }
        },
    )
}

// MARK: - Helpers

private fun historySecondary(entry: SyncedActivityService.HistoryEntry): String =
    listOfNotNull(
        runCatching { URL(entry.url).host }.getOrNull(),
        entry.lastVisit?.let { relative(it) },
    ).joinToString(" · ")

private fun relative(date: Date): String =
    DateUtils.getRelativeTimeSpanString(
        date.time,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()

internal fun filterHistory(
    entries: List<SyncedActivityService.HistoryEntry>,
    query: String,
): List<SyncedActivityService.HistoryEntry> {
    if (query.isEmpty()) return entries
    return entries.filter {
        it.title.contains(query, ignoreCase = true) || it.url.contains(query, ignoreCase = true)
    }
}
