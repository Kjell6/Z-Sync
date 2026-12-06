package de.kjell.zencompanion.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserHistory
import de.kjell.zencompanion.data.BrowserVisit
import de.kjell.zencompanion.data.ClosedPage
import de.kjell.zencompanion.data.ClosedPageReason
import de.kjell.zencompanion.data.ClosedPages
import de.kjell.zencompanion.data.searchVisits
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListCardCorner
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.liftBorder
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
 * The pages opened in this browser, newest first and grouped by day: the
 * history view of the archive sheet, a step behind its "…" menu. The same card
 * look as the Settings and Activity sheets: a quiet day label over one lift
 * card, favicons, app colours only.
 *
 * The search field looks through the history alone; closed tabs have their own
 * screen and their own order.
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(zen.grouped),
    ) {
        ArchivePageHeading(
            text = stringResource(R.string.archive_history),
            modifier = Modifier.padding(horizontal = 20.dp),
        )

        // Filled field, app-toned instead of Material outline.
        TextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = zen.ink.copy(alpha = 0.5f))
            },
            placeholder = {
                Text(
                    text = stringResource(R.string.history_search),
                    style = ZenType.rounded(15, FontWeight.Normal),
                    color = zen.ink.copy(alpha = 0.4f),
                )
            },
            textStyle = ZenType.rounded(15, FontWeight.Normal),
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = zen.lift,
                unfocusedContainerColor = zen.lift,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = zen.accent,
                focusedTextColor = zen.ink,
                unfocusedTextColor = zen.ink,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .border(liftBorder(), RoundedCornerShape(16.dp)),
        )

        if (found.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(
                        if (query.isBlank()) R.string.history_empty else R.string.history_no_results,
                    ),
                    style = ZenType.rounded(15, FontWeight.Medium),
                    color = zen.ink.copy(alpha = 0.55f),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 6.dp,
                    bottom = 32.dp,
                ),
            ) {
                days.forEachIndexed { dayIndex, (day, group) ->
                    // One item per label and one per row: a day of history
                    // only composes as far as it is scrolled to.
                    item(key = DAY_KEY + day) {
                        DayLabel(
                            label = dayHeader.textFor(day),
                            spaced = dayIndex > 0,
                        )
                    }
                    itemsIndexed(group, key = { _, visit -> visit.url }) { index, visit ->
                        DayRow(
                            visit = visit,
                            time = timeFormat.format(Date(visit.lastVisited)),
                            first = index == 0,
                            last = index == group.lastIndex,
                            onOpen = { onOpen(visit.url) },
                            onDelete = { BrowserHistory.remove(visit) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Every page this browser closed, newest first: the archive sheet's first
 * screen, under its "Closed Tabs" heading. The list is grouped by the day a
 * page closed, with the same day labels the history uses.
 *
 * The whole list is here — a "Show all" tap deeper is gone with the phone's
 * history moving behind the sheet's menu.
 */
@Composable
internal fun ClosedTabsContent(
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
    val heading = stringResource(R.string.archive_closed_tabs)

    if (entries.isEmpty()) {
        // The heading stays: an empty screen still says what it is empty of.
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(zen.grouped)
                .padding(horizontal = 20.dp),
        ) {
            ArchivePageHeading(text = heading)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Inventory2,
                        contentDescription = null,
                        tint = zen.ink.copy(alpha = 0.3f),
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        text = stringResource(R.string.archive_empty_closed),
                        style = ZenType.rounded(15, FontWeight.Medium),
                        color = zen.ink.copy(alpha = 0.55f),
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }
            }
        }
    } else {
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .background(zen.grouped),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 6.dp,
                bottom = 32.dp,
            ),
        ) {
            item(key = CLOSED_HEADING_KEY) {
                ArchivePageHeading(text = heading)
            }
            days.forEachIndexed { dayIndex, (day, group) ->
                // One item per label and one per row: a day of closed pages
                // only composes as far as it is scrolled to.
                item(key = DAY_KEY + day) {
                    ArchiveSectionLabel(
                        text = dayHeader.textFor(day),
                        spaced = dayIndex > 0,
                    )
                }
                itemsIndexed(group, key = { _, page -> page.id }) { index, page ->
                    ClosedDayRow(
                        page = page,
                        first = index == 0,
                        last = index == group.lastIndex,
                        onOpen = { onOpen(page) },
                        onDelete = { ClosedPages.remove(page.id) },
                    )
                }
            }
        }
    }
}

/**
 * One closed page in its day's card. The card's own round corners sit on the
 * day's first and last row, so separate items still read as one card.
 */
@Composable
private fun ClosedDayRow(
    page: ClosedPage,
    first: Boolean,
    last: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val zen = LocalZenColors.current
    val shape = RoundedCornerShape(
        topStart = if (first) ZenListCardCorner else 0.dp,
        topEnd = if (first) ZenListCardCorner else 0.dp,
        bottomStart = if (last) ZenListCardCorner else 0.dp,
        bottomEnd = if (last) ZenListCardCorner else 0.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(zen.cell),
    ) {
        ClosedPageItem(
            page = page,
            onOpen = onOpen,
            onDelete = onDelete,
        )
    }
}

/**
 * One page in "Closed Tabs": the history row's own shape, with when it closed
 * at the end and, for a page the browser let go of itself, a word on why.
 * Swiping it to the side deletes it, the way a list on this platform does.
 */
@Composable
private fun ClosedPageItem(page: ClosedPage, onOpen: () -> Unit, onDelete: () -> Unit) {
    val zen = LocalZenColors.current
    val deleteLabel = stringResource(R.string.history_delete)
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
            headline = page.title ?: page.host,
            supportingText = supporting,
            singleLine = true,
            onClick = onOpen,
            modifier = Modifier
                // The card's own fill, opaque, so the swipe background never
                // shows through the row at rest.
                .background(zen.cell)
                // A swipe alone would leave screen readers no way to delete.
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(deleteLabel) {
                            onDelete()
                            true
                        },
                    )
                },
            leadingContent = { Favicon(urlString = page.url, size = 26.dp) },
            trailingContent = {
                Text(
                    text = closedAt,
                    style = ZenType.rounded(12, FontWeight.Normal),
                    color = zen.ink.copy(alpha = 0.4f),
                    maxLines = 1,
                )
            },
        )
    }
}

/** Day headers are keyed by their day value, which no URL can equal. */
private const val DAY_KEY = "history-day-"

/** The "Closed Tabs" heading is one list item, keyed apart from any day. */
private const val CLOSED_HEADING_KEY = "archive-closed-tabs"

/** One day's label above its card; [spaced] keeps the gap between sections. */
@Composable
private fun DayLabel(label: String, spaced: Boolean) {
    ArchiveSectionLabel(text = label, spaced = spaced)
}

/**
 * A page's own title above its list, read the way iOS draws the archive page:
 * large, bold, in the app's ink, with room before the first day label so it
 * never passes for one of them. The same `headlineSmall` the Settings sheet
 * uses for its page titles.
 */
@Composable
private fun ArchivePageHeading(text: String, modifier: Modifier = Modifier) {
    val zen = LocalZenColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        color = zen.ink,
        modifier = modifier
            .padding(start = 4.dp, top = 6.dp, bottom = 18.dp)
            // A screen reader announces it as the page heading it is.
            .semantics { heading() },
    )
}

@Composable
private fun ArchiveSectionLabel(text: String, spaced: Boolean) {
    val zen = LocalZenColors.current
    Text(
        text = text,
        style = ZenType.rounded(12, FontWeight.SemiBold).copy(letterSpacing = 0.8.sp),
        color = zen.ink.copy(alpha = 0.4f),
        modifier = Modifier.padding(
            start = 4.dp,
            top = if (spaced) 22.dp else 0.dp,
            bottom = 8.dp,
        ),
    )
}

/**
 * One page in a day's card. The card's own round corners sit on the day's
 * first and last row, so separate items still read as one card. Its own key
 * is the URL, so a deleted entry doesn't hand its swipe state to the row that
 * takes its place.
 */
@Composable
private fun DayRow(
    visit: BrowserVisit,
    time: String,
    first: Boolean,
    last: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val zen = LocalZenColors.current
    val shape = RoundedCornerShape(
        topStart = if (first) ZenListCardCorner else 0.dp,
        topEnd = if (first) ZenListCardCorner else 0.dp,
        bottomStart = if (last) ZenListCardCorner else 0.dp,
        bottomEnd = if (last) ZenListCardCorner else 0.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(zen.cell),
    ) {
        VisitRow(
            visit = visit,
            time = time,
            onOpen = onOpen,
            onDelete = onDelete,
        )
    }
}

/**
 * One page in the day's card. Swiping it to the side deletes it, the way a
 * list on this platform does.
 */
@Composable
private fun VisitRow(visit: BrowserVisit, time: String, onOpen: () -> Unit, onDelete: () -> Unit) {
    val zen = LocalZenColors.current
    val deleteLabel = stringResource(R.string.history_delete)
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
            headline = visit.title.ifEmpty { visit.host },
            supportingText = "$time · ${visit.displayAddress}",
            singleLine = true,
            onClick = onOpen,
            modifier = Modifier
                // The card's own fill, opaque, so the swipe background never
                // shows through the row at rest.
                .background(zen.cell)
                // A swipe alone would leave screen readers no way to delete.
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(deleteLabel) {
                            onDelete()
                            true
                        },
                    )
                },
            leadingContent = { Favicon(urlString = visit.url, size = 26.dp) },
        )
    }
}
