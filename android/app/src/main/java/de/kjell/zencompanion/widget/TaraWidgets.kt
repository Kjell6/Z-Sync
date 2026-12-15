package de.kjell.zencompanion.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.background
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as GlanceColor
import de.kjell.zencompanion.R
import org.json.JSONArray

private val RefreshKey = intPreferencesKey("refresh")

/** Every widget, for redrawing them all at once. */
object TaraWidgets {
    private val all: List<TaraWidget>
        get() = listOf(SearchWidget(), ActionsWidget(), EssentialsWidget(), SpacesWidget(), SpaceWidget())

    /** Redraws every placed widget; false when one of them could not be. */
    suspend fun updateAll(context: Context): Boolean =
        all.map { widget -> runCatching { widget.refreshAll(context) }.getOrDefault(false) }.all { it }
}

/** A widget at least this wide takes its wide layout (iOS: medium). */
private val WideFrom = 220.dp

/** Base for the widgets: reads the data, sizes exactly, draws [Content]. */
abstract class TaraWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = WidgetData.load(context)
        val first = data to prepare(context, id, data)
        provideContent {
            // A running session only recomposes on update(), so a refresh
            // bumps this counter and the data and choice are read again.
            val version = currentState(RefreshKey) ?: 0
            var shown by remember { mutableStateOf(first) }
            LaunchedEffect(version) {
                val fresh = WidgetData.load(context)
                shown = fresh to prepare(context, id, fresh)
            }
            Box(GlanceModifier.widgetGround()) { Content(shown.first, shown.second) }
        }
    }

    /** Redraws one widget with fresh data and its current choice. */
    suspend fun refresh(context: Context, id: GlanceId) {
        updateAppWidgetState(context, id) { it[RefreshKey] = (it[RefreshKey] ?: 0) + 1 }
        update(context, id)
    }

    /** One widget that fails does not keep the others from their redraw. */
    suspend fun refreshAll(context: Context): Boolean =
        GlanceAppWidgetManager(context).getGlanceIds(javaClass)
            .map { id -> runCatching { refresh(context, id) }.isSuccess }
            .all { it }

    /** Anything a widget looks up once per draw, e.g. its configured space. */
    open suspend fun prepare(context: Context, id: GlanceId, data: WidgetData): String? = null

    @Composable
    abstract fun Content(data: WidgetData, extra: String?)
}

// ---- Search -------------------------------------------------------------------

/** Small: the mark and the search field. Wide: the search essentials above it. */
class SearchWidget : TaraWidget() {
    @Composable
    override fun Content(data: WidgetData, extra: String?) {
        val size = LocalSize.current
        if (size.width < WideFrom) {
            // Beside the field too.
            Column(GlanceModifier.fillMaxSize().clickable(open(WidgetLink.Search)).padding(WidgetInset)) {
                Box(GlanceModifier.padding(start = 4.dp, top = 4.dp)) { TaraMark(26.dp) }
                Spacer(GlanceModifier.defaultWeight())
                SearchPill(showsMark = false)
            }
        } else {
            val gridHeight = size.height - WidgetInset * 2 - 46.dp - TileGap
            val width = size.width - WidgetInset * 2
            Column(GlanceModifier.fillMaxSize().padding(WidgetInset)) {
                // As in the Essentials widget, at most two rows: the first eight.
                val essentials = data.essentials.take(8)
                if (essentials.isEmpty()) {
                    GhostTiles(listOf(3, 3), gridHeight) { AddEssentialsLabel() }
                } else {
                    EssentialsGrid(
                        essentials,
                        EssentialsLayout.chunk(essentials.size, EssentialsLayout.appColumns(essentials.size)),
                        width,
                        gridHeight,
                        gap = 6.dp,
                    )
                }
                Spacer(GlanceModifier.height(TileGap))
                SearchPill(showsMark = true)
            }
        }
    }
}

// ---- Actions ------------------------------------------------------------------

/** Search and the app's main ways in. Spaces only with an account. */
class ActionsWidget : TaraWidget() {
    @Composable
    override fun Content(data: WidgetData, extra: String?) {
        val size = LocalSize.current
        val spaces = data.signedIn
        if (size.width < WideFrom) {
            Column(GlanceModifier.fillMaxSize().padding(10.dp)) {
                if (spaces) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        SearchTile(horizontal = false, modifier = GlanceModifier.defaultWeight())
                        Spacer(GlanceModifier.width(TileGap))
                        ActionTile(WidgetLink.Tabs, GlanceModifier.defaultWeight())
                    }
                    Spacer(GlanceModifier.height(TileGap))
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        ActionTile(WidgetLink.Spaces, GlanceModifier.defaultWeight())
                        Spacer(GlanceModifier.width(TileGap))
                        ActionTile(WidgetLink.Bookmarks, GlanceModifier.defaultWeight())
                    }
                } else {
                    // Without spaces, search takes the whole top row.
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        SearchTile(horizontal = true, modifier = GlanceModifier.defaultWeight())
                    }
                    Spacer(GlanceModifier.height(TileGap))
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        ActionTile(WidgetLink.Tabs, GlanceModifier.defaultWeight())
                        Spacer(GlanceModifier.width(TileGap))
                        ActionTile(WidgetLink.Bookmarks, GlanceModifier.defaultWeight())
                    }
                }
            }
        } else {
            Column(GlanceModifier.fillMaxSize().padding(WidgetInset)) {
                SearchPill(showsMark = true)
                Spacer(GlanceModifier.height(TileGap))
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    ActionTile(WidgetLink.Tabs, GlanceModifier.defaultWeight())
                    if (spaces) {
                        Spacer(GlanceModifier.width(TileGap))
                        ActionTile(WidgetLink.Spaces, GlanceModifier.defaultWeight())
                    }
                    Spacer(GlanceModifier.width(TileGap))
                    ActionTile(WidgetLink.Bookmarks, GlanceModifier.defaultWeight())
                }
            }
        }
    }

    @Composable
    private fun SearchTile(horizontal: Boolean, modifier: GlanceModifier) {
        val context = LocalContext.current
        val label = context.getString(R.string.widget_search)
        Box(
            modifier.fillMaxHeight().tile(WidgetInk.accent).clickable(open(WidgetLink.Search)),
            contentAlignment = Alignment.Center,
        ) {
            if (horizontal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.widget_ic_search, 20.dp, WidgetInk.onAccent)
                    Spacer(GlanceModifier.width(7.dp))
                    Label(label, 14.sp, WidgetInk.onAccent, FontWeight.Bold)
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Glyph(R.drawable.widget_ic_search, 21.dp, WidgetInk.onAccent)
                    Spacer(GlanceModifier.height(6.dp))
                    Label(label, 12.sp, WidgetInk.onAccent, FontWeight.Bold)
                }
            }
        }
    }

    @Composable
    private fun ActionTile(link: WidgetLink, modifier: GlanceModifier) {
        val context = LocalContext.current
        val (icon, title) = when (link) {
            WidgetLink.Tabs -> R.drawable.widget_ic_tabs to R.string.widget_tabs
            WidgetLink.Spaces -> R.drawable.widget_ic_spaces to R.string.widget_spaces
            else -> R.drawable.widget_ic_bookmark to R.string.widget_bookmarks
        }
        Box(modifier.fillMaxHeight().tile().clickable(open(link)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(icon, 21.dp, WidgetInk.ink)
                Spacer(GlanceModifier.height(6.dp))
                Label(context.getString(title), 12.sp, WidgetInk.ink, FontWeight.Medium)
            }
        }
    }
}

// ---- Essentials ---------------------------------------------------------------

/** The search essentials, icons only, filling the widget. */
class EssentialsWidget : TaraWidget() {
    @Composable
    override fun Content(data: WidgetData, extra: String?) {
        val size = LocalSize.current
        val small = size.width < WideFrom
        val inset = 10.dp
        val width = size.width - inset * 2
        val height = size.height - inset * 2
        // The app keeps up to twenty; the widget shows the first ones that
        // still fit as tappable tiles: six small, three rows wide.
        val essentials = data.essentials.take(if (small) 6 else 12)
        Box(GlanceModifier.fillMaxSize().padding(inset), contentAlignment = Alignment.Center) {
            if (essentials.isEmpty()) {
                GhostTiles(if (small) listOf(2, 2) else listOf(4), height) { AddEssentialsLabel() }
            } else {
                val rows = if (small) {
                    EssentialsLayout.fillingRows(essentials.size, width.value, height.value, TileGap.value)
                } else {
                    EssentialsLayout.chunk(essentials.size, EssentialsLayout.appColumns(essentials.size))
                }
                EssentialsGrid(essentials, rows, width, height, TileGap)
            }
        }
    }
}

/**
 * Essentials in [rows] over [width] × [height]: each row fills the width,
 * tiles never taller than wide, the block centred.
 */
@Composable
private fun EssentialsGrid(
    essentials: List<WidgetData.Essential>,
    rows: List<Int>,
    width: Dp,
    height: Dp,
    gap: Dp,
) {
    val context = LocalContext.current
    val columns = rows.maxOrNull() ?: 1
    val columnWidth = (width - gap * (columns - 1)) / columns
    val rowHeight = minOf((height - gap * (rows.size - 1)) / rows.size, columnWidth)
    val iconSide = minOf(40.dp, maxOf(22.dp, minOf(columnWidth, rowHeight) * 0.5f))
    var index = 0
    Box(GlanceModifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        Column {
            rows.forEachIndexed { rowIndex, count ->
                if (rowIndex > 0) Spacer(GlanceModifier.height(gap))
                val row = essentials.subList(index, minOf(index + count, essentials.size))
                index += count
                Row(GlanceModifier.width(width).height(rowHeight)) {
                    row.forEachIndexed { column, essential ->
                        if (column > 0) Spacer(GlanceModifier.width(gap))
                        Box(
                            GlanceModifier.defaultWeight().fillMaxHeight().tile()
                                .clickable(open(WidgetLink.Open(essential.url))),
                            contentAlignment = Alignment.Center,
                        ) {
                            val icon = iconImage(context, essential.iconFile)
                            if (icon != null) {
                                Image(
                                    provider = icon,
                                    contentDescription = essential.title,
                                    modifier = GlanceModifier.size(iconSide).cornerRadius(6.dp),
                                    contentScale = ContentScale.Fit,
                                    colorFilter = if (essential.tintsIcon) ColorFilter.tint(WidgetInk.ink) else null,
                                )
                            } else {
                                Text(
                                    text = essential.letter,
                                    style = TextStyle(
                                        color = WidgetInk.quiet,
                                        fontSize = (iconSide.value * 0.6f).sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- Spaces -------------------------------------------------------------------

/** Every space as a card in its own gradient. Small holds four, wide six. */
class SpacesWidget : TaraWidget() {
    override suspend fun prepare(context: Context, id: GlanceId, data: WidgetData): String? {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        return SpaceWidgetChoice.encode(SpaceWidgetChoice.getAll(context, widgetId))
    }

    @Composable
    override fun Content(data: WidgetData, extra: String?) {
        val size = LocalSize.current
        val small = size.width < WideFrom
        // The spaces picked for this widget, in the order picked; until then
        // (or when none of them is left) the first ones.
        val picked = SpaceWidgetChoice.decode(extra)
            .mapNotNull { id -> data.spaces.firstOrNull { it.id == id } }
        val spaces = picked.ifEmpty { data.spaces }.take(if (small) 4 else 6)
        // As on iOS: four wide make two rows of two, not three and one.
        val count = spaces.size
        val columns = if (small) minOf(2, count) else if (count <= 3) count else if (count == 4) 2 else 3
        Box(GlanceModifier.fillMaxSize().padding(10.dp)) {
            if (spaces.isEmpty()) {
                GhostTiles(if (small) listOf(2, 2) else listOf(3, 3), size.height - 20.dp) { NoSpaces() }
            } else {
                Column(GlanceModifier.fillMaxSize()) {
                    spaces.chunked(columns).forEachIndexed { rowIndex, row ->
                        if (rowIndex > 0) Spacer(GlanceModifier.height(TileGap))
                        Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                            row.forEachIndexed { column, space ->
                                if (column > 0) Spacer(GlanceModifier.width(TileGap))
                                SpaceCard(space, GlanceModifier.defaultWeight())
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SpaceCard(space: WidgetData.Space, modifier: GlanceModifier) {
        Box(
            modifier.fillMaxHeight().cornerRadius(R.dimen.widget_tile_radius).clickable(open(WidgetLink.Space(space.id))),
        ) {
            SpaceBackdrop(space)
            Column(GlanceModifier.fillMaxSize().padding(10.dp)) {
                SpaceIcon(space, 18.dp)
                Spacer(GlanceModifier.defaultWeight())
                Label(space.name, 13.sp, WidgetInk.onSpace(space.isDark), FontWeight.Bold)
            }
        }
    }
}

/** Shown where spaces would be when there are none: they come from Zen. */
@Composable
internal fun NoSpaces() {
    val context = LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = context.getString(R.string.widget_no_spaces),
            style = TextStyle(color = WidgetInk.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
        )
        Spacer(GlanceModifier.height(2.dp))
        Text(
            text = context.getString(R.string.widget_spaces_from_zen),
            style = TextStyle(color = WidgetInk.quiet, fontSize = 12.sp, textAlign = TextAlign.Center),
        )
    }
}

/** One space, picked when the widget is placed, in the space's own colours. */
class SpaceWidget : TaraWidget() {
    override suspend fun prepare(context: Context, id: GlanceId, data: WidgetData): String? {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        return SpaceWidgetChoice.get(context, widgetId)
    }

    @Composable
    override fun Content(data: WidgetData, extra: String?) {
        // The picked space, or the first one until a space is picked.
        val space = data.spaces.firstOrNull { it.id == extra } ?: data.spaces.firstOrNull()
        if (space == null) {
            Box(GlanceModifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) { NoSpaces() }
            return
        }
        Box(GlanceModifier.fillMaxSize().clickable(open(WidgetLink.Space(space.id)))) {
            SpaceBackdrop(space)
            Column(GlanceModifier.fillMaxSize().padding(WidgetInset)) {
                Box(
                    GlanceModifier.size(38.dp).background(spaceChip(space.isDark)).cornerRadius(11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SpaceIcon(space, 20.dp)
                }
                Spacer(GlanceModifier.defaultWeight())
                Label(space.name, 22.sp, WidgetInk.onSpace(space.isDark), FontWeight.Bold)
            }
        }
    }

    /** The icon's chip: a veil of the card's ink. */
    private fun spaceChip(isDark: Boolean?): GlanceColor = when (isDark) {
        true -> ColorProvider(day = Color.White.copy(alpha = 0.14f), night = Color.White.copy(alpha = 0.14f))
        false -> ColorProvider(day = Color.Black.copy(alpha = 0.10f), night = Color.Black.copy(alpha = 0.10f))
        null -> WidgetInk.tile
    }
}

// ---- Receivers ----------------------------------------------------------------

class SearchWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SearchWidget()
}

class ActionsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ActionsWidget()
}

class EssentialsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = EssentialsWidget()
}

class SpacesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SpacesWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { SpaceWidgetChoice.clear(context, it) }
    }
}

class SpaceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SpaceWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { SpaceWidgetChoice.clear(context, it) }
    }
}

/** The space(s) each placed Space or Spaces widget shows, by widget id. */
internal object SpaceWidgetChoice {
    private fun prefs(context: Context) =
        context.getSharedPreferences("tara_widgets", Context.MODE_PRIVATE)

    fun get(context: Context, widgetId: Int): String? = prefs(context).getString("space_$widgetId", null)

    fun set(context: Context, widgetId: Int, spaceId: String) {
        prefs(context).edit().putString("space_$widgetId", spaceId).apply()
    }

    /** The spaces a Spaces widget shows, in the order they were picked. */
    fun getAll(context: Context, widgetId: Int): List<String> =
        decode(prefs(context).getString("spaces_$widgetId", null))

    fun setAll(context: Context, widgetId: Int, spaceIds: List<String>) {
        prefs(context).edit().putString("spaces_$widgetId", encode(spaceIds)).apply()
    }

    /** As JSON: a space's id may hold any character, a comma included. */
    fun encode(spaceIds: List<String>): String = JSONArray(spaceIds).toString()

    fun decode(raw: String?): List<String> = runCatching {
        JSONArray(raw.orEmpty()).let { ids -> List(ids.length()) { ids.getString(it) } }
    }.getOrDefault(emptyList())

    fun clear(context: Context, widgetId: Int) {
        prefs(context).edit().remove("space_$widgetId").remove("spaces_$widgetId").apply()
    }
}
