package de.kjell.zencompanion.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserHistory
import de.kjell.zencompanion.data.BrowserVisit
import de.kjell.zencompanion.data.ClosedPage
import de.kjell.zencompanion.data.ClosedPageReason
import de.kjell.zencompanion.data.ClosedPages
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.searchVisits
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.sheets.SettingsKeptLifetimeRow
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenEmptyState
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListSectionLabel
import de.kjell.zencompanion.ui.theme.ZenSearchField
import de.kjell.zencompanion.ui.theme.ZenSwipeToDelete
import de.kjell.zencompanion.ui.theme.zenLazySegment
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The start of the day a visit fell on, for grouping the list. */
internal fun dayOf(time: Long, calendar: Calendar = Calendar.getInstance()): Long {
    calendar.timeInMillis = time
    calendar.set(Calendar.HOUR_OF_DAY, 0)
    calendar.set(Calendar.MINUTE, 0)
    calendar.set(Calendar.SECOND, 0)
    calendar.set(Calendar.MILLISECOND, 0)
    return calendar.timeInMillis
}

/**
 * The day above a group of history rows, read the way iOS reads a list of
 * days: "Today", "Yesterday", then the weekday for the past week, then the
 * date. Always written in English, like the rest of the app: the device's own
 * language would print "Mittwoch, 2. Dezember 2026" under an English list.
 */
internal class HistoryDayHeader(
    private val todayLabel: String,
    private val yesterdayLabel: String,
    locale: Locale = Locale.ENGLISH,
    private val calendar: Calendar = Calendar.getInstance(),
) {
    private val weekday = SimpleDateFormat("EEEE", locale).apply { timeZone = calendar.timeZone }
    private val date = DateFormat.getDateInstance(DateFormat.FULL, locale).apply {
        timeZone = calendar.timeZone
    }

    fun textFor(time: Long, now: Long = System.currentTimeMillis()): String {
        val start = dayOf(time, calendar)
        val today = dayOf(now, calendar)
        if (start == today) return todayLabel
        if (start == startOfDaysAgo(1, today)) return yesterdayLabel
        // The last week keeps its weekday; anything older needs the date.
        if (start >= startOfDaysAgo(6, today)) return weekday.format(Date(time))
        return date.format(Date(time))
    }

    private fun startOfDaysAgo(days: Int, today: Long): Long {
        calendar.timeInMillis = today
        calendar.add(Calendar.DAY_OF_YEAR, -days)
        return calendar.timeInMillis
    }
}

/**
 * This phone's history, newest first, grouped by day: the archive sheet's
 * history view. Every day is one segmented Material list, the same as the
 * Settings groups. The search field looks through the history alone.
 */
@Composable
internal fun BrowserHistoryContent(
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    val visits by BrowserHistory.visits.collectAsState()
    var query by remember { mutableStateOf("") }
    val found = remember(visits, query) { searchVisits(visits, query) }
    val days = remember(found) {
        // One calendar for the whole grouping: `dayOf` resets it on every call.
        val calendar = Calendar.getInstance()
        found.groupBy { dayOf(it.lastVisited, calendar) }.toList()
    }
    val todayLabel = stringResource(R.string.history_today)
    val yesterdayLabel = stringResource(R.string.history_yesterday)
    val dayHeader = remember(todayLabel, yesterdayLabel) {
        HistoryDayHeader(todayLabel, yesterdayLabel)
    }
    val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val deleteLabel = stringResource(R.string.history_delete)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(zen.grouped),
    ) {
        // The sheet's bar names the page; no second heading under it.
        ZenSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.history_search),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )

        if (found.isEmpty()) {
            ZenEmptyState(
                title = stringResource(
                    if (query.isBlank()) R.string.history_empty else R.string.history_no_results,
                ),
                icon = Icons.Outlined.History,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            ) {
                days.forEachIndexed { dayIndex, (day, group) ->
                    // One item per label and one per row: a day of history
                    // only composes as far as it is scrolled to.
                    item(key = DAY_KEY + day) {
                        ZenListSectionLabel(text = dayHeader.textFor(day), spaced = dayIndex > 0)
                    }
                    itemsIndexed(group, key = { _, visit -> visit.url }) { index, visit ->
                        ZenSwipeToDelete(
                            deleteLabel = deleteLabel,
                            onDelete = { BrowserHistory.remove(visit) },
                            modifier = Modifier.zenLazySegment(index, group.size),
                        ) {
                            VisitItem(
                                visit = visit,
                                time = timeFormat.format(Date(visit.lastVisited)),
                                onOpen = { onOpen(visit.url) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The archive's first page: when unused tabs are archived, then every page this
 * phone closed, newest first and grouped under the day it closed.
 *
 * The lifetime row on top is the same choice as Settings → Tabs, so the page
 * says what it holds and where that comes from; it stays in reach when the
 * list is empty.
 */
@Composable
internal fun ClosedTabsContent(
    lifetime: KeptPageLifetime,
    onSetLifetime: (KeptPageLifetime) -> Unit,
    onOpen: (ClosedPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    val entries by ClosedPages.entries.collectAsState()
    val todayLabel = stringResource(R.string.history_today)
    val yesterdayLabel = stringResource(R.string.history_yesterday)
    val dayHeader = remember(todayLabel, yesterdayLabel) {
        HistoryDayHeader(todayLabel, yesterdayLabel)
    }
    val days = remember(entries) {
        // One calendar for the whole grouping: `dayOf` resets it on every call.
        val calendar = Calendar.getInstance()
        entries.groupBy { dayOf(it.closedAt, calendar) }.toList()
    }
    val deleteLabel = stringResource(R.string.history_delete)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(zen.grouped),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item(key = LIFETIME_KEY) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZenListGroup {
                    SettingsKeptLifetimeRow(lifetime = lifetime, onSetKeptPageLifetime = onSetLifetime)
                }
                Text(
                    text = lifetime.archiveFooter(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (entries.isEmpty()) {
            item(key = EMPTY_KEY) {
                ZenEmptyState(
                    title = stringResource(R.string.archive_empty_title),
                    message = stringResource(R.string.archive_empty_text),
                    icon = Icons.Outlined.Inventory2,
                    fillHeight = false,
                    modifier = Modifier.padding(top = 48.dp),
                )
            }
        }
        days.forEach { (day, group) ->
            item(key = DAY_KEY + day) {
                ZenListSectionLabel(text = dayHeader.textFor(day), spaced = true)
            }
            itemsIndexed(group, key = { _, page -> page.id }) { index, page ->
                ZenSwipeToDelete(
                    deleteLabel = deleteLabel,
                    onDelete = { ClosedPages.remove(page.id) },
                    modifier = Modifier.zenLazySegment(index, group.size),
                ) {
                    ClosedPageItem(page = page, onOpen = { onOpen(page) })
                }
            }
        }
    }
}

/** The archive's note under its lifetime row: what lands there, and when. */
@Composable
private fun KeptPageLifetime.archiveFooter(): String = stringResource(
    when (this) {
        KeptPageLifetime.TWELVE_HOURS -> R.string.archive_footer_twelve_hours
        KeptPageLifetime.DAY -> R.string.archive_footer_twenty_four_hours
        KeptPageLifetime.THREE_DAYS -> R.string.archive_footer_three_days
        KeptPageLifetime.WEEK -> R.string.archive_footer_week
        KeptPageLifetime.MONTH -> R.string.archive_footer_month
        KeptPageLifetime.NEVER -> R.string.archive_footer_never
    },
)

/**
 * One page in "Closed Tabs": when it closed at the end and, for a page the
 * browser let go of itself, a word on why.
 */
@Composable
private fun ClosedPageItem(page: ClosedPage, onOpen: () -> Unit) {
    val supporting = if (page.reason == ClosedPageReason.AUTOMATIC) {
        "${page.host} · ${stringResource(R.string.archive_closed_automatically)}"
    } else {
        page.host
    }
    val closedAt = remember(page.closedAt) {
        DateUtils.getRelativeTimeSpanString(
            page.closedAt,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
        ).toString()
    }
    ZenListItem(
        headline = page.title ?: page.host,
        supportingText = supporting,
        singleLine = true,
        onClick = onOpen,
        leadingContent = { Favicon(urlString = page.url, size = 26.dp) },
        trailingContent = {
            Text(
                text = closedAt,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        },
    )
}

/** One visited page: its title, the time and its address. */
@Composable
private fun VisitItem(visit: BrowserVisit, time: String, onOpen: () -> Unit) {
    ZenListItem(
        headline = visit.title.ifEmpty { visit.host },
        supportingText = "$time · ${visit.displayAddress}",
        singleLine = true,
        onClick = onOpen,
        leadingContent = { Favicon(urlString = visit.url, size = 26.dp) },
    )
}

/** Day headers are keyed by their day value, which no URL can equal. */
private const val DAY_KEY = "history-day-"

/** The archive's lifetime row and its empty state, keyed apart from any page. */
private const val LIFETIME_KEY = "archive-lifetime"
private const val EMPTY_KEY = "archive-empty"
