package de.kjell.zencompanion.widget

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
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
import androidx.glance.text.TextStyle
import androidx.compose.ui.graphics.compositeOver
import androidx.glance.unit.ColorProvider as GlanceColor
import de.kjell.zencompanion.MainActivity
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.theme.AccentDark
import de.kjell.zencompanion.ui.theme.AccentLight
import de.kjell.zencompanion.ui.theme.GroupedDark
import de.kjell.zencompanion.ui.theme.GroupedLight
import de.kjell.zencompanion.ui.theme.InkDark
import de.kjell.zencompanion.ui.theme.InkLight
import de.kjell.zencompanion.ui.theme.LiftDark
import de.kjell.zencompanion.ui.theme.LiftLight
import de.kjell.zencompanion.ui.theme.OnAccentDark
import de.kjell.zencompanion.ui.theme.OnAccentLight
import de.kjell.zencompanion.ui.theme.SpaceDark
import de.kjell.zencompanion.ui.theme.SpaceLight
import java.io.File

/**
 * The widgets' look (iOS `WidgetStyle`): the settings pages' flat ground, the
 * app's lift tiles, its ink and its one filled accent. Every colour follows
 * light and dark mode on its own.
 */
internal object WidgetInk {
    val ground = ColorProvider(day = GroupedLight, night = GroupedDark)
    // Composited onto the ground: a tinted drawable drops a night colour's
    // alpha, which turned the dark tiles white.
    val tile = ColorProvider(day = LiftLight.compositeOver(GroupedLight), night = LiftDark.compositeOver(GroupedDark))
    val ink = ColorProvider(day = InkLight, night = InkDark)
    val quiet = ColorProvider(day = InkLight.copy(alpha = 0.55f), night = InkDark.copy(alpha = 0.55f))
    val accent = ColorProvider(day = AccentLight, night = AccentDark)
    val onAccent = ColorProvider(day = OnAccentLight, night = OnAccentDark)
    /** The ground under a space card, before its gradient. */
    val spaceGround = ColorProvider(day = SpaceLight, night = SpaceDark)

    /** Ink on a space card: fixed for a coloured space, following the system otherwise. */
    fun onSpace(isDark: Boolean?): GlanceColor = when (isDark) {
        true -> ColorProvider(day = Color.White, night = Color.White)
        false -> ColorProvider(day = Color.Black, night = Color.Black)
        null -> ink
    }
}

/** The gap between tiles and the widget's inset, as on iOS. */
internal val TileGap = 8.dp
internal val WidgetInset = 12.dp

/** The widget's ground, in the launcher's widget corner. */
internal fun GlanceModifier.widgetGround(): GlanceModifier =
    fillMaxSize()
        .appWidgetBackground()
        .background(ImageProvider(R.drawable.widget_background), colorFilter = ColorFilter.tint(WidgetInk.ground))
        .cornerRadius(R.dimen.widget_radius)

/** A tile: the app's lift, or [fill] for the one filled control. */
internal fun GlanceModifier.tile(fill: GlanceColor = WidgetInk.tile): GlanceModifier =
    background(ImageProvider(R.drawable.widget_tile), colorFilter = ColorFilter.tint(fill))
        .cornerRadius(R.dimen.widget_tile_radius)

/** Opens the app at [link]. */
@Composable
internal fun open(link: WidgetLink): Action {
    val context = LocalContext.current
    return actionStartActivity(widgetIntent(context, link))
}

internal fun widgetIntent(context: Context, link: WidgetLink): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(link.uri), context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** One picture the app drew for the widgets, or null when it is gone. */
internal fun iconImage(context: Context, file: String?): ImageProvider? {
    file ?: return null
    val path = File(WidgetData.iconsDirectory(context), file)
    val bitmap = runCatching { BitmapFactory.decodeFile(path.path) }.getOrNull() ?: return null
    return ImageProvider(bitmap)
}

@Composable
internal fun Glyph(res: Int, size: Dp, color: GlanceColor) {
    Image(
        provider = ImageProvider(res),
        contentDescription = null,
        modifier = GlanceModifier.size(size),
        colorFilter = ColorFilter.tint(color),
    )
}

@Composable
internal fun Label(text: String, size: TextUnit, color: GlanceColor, weight: FontWeight = FontWeight.Medium) {
    Text(text = text, maxLines = 1, style = TextStyle(color = color, fontSize = size, fontWeight = weight))
}

/** Tara's mark: the app icon's two rings, in the ink. */
@Composable
internal fun TaraMark(size: Dp) {
    Glyph(R.drawable.widget_rings, size, WidgetInk.ink)
}

/** The search field the Search and Actions widgets share. */
@Composable
internal fun SearchPill(showsMark: Boolean, modifier: GlanceModifier = GlanceModifier) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .tile()
            .padding(start = 15.dp, end = if (showsMark) 13.dp else 15.dp)
            .clickable(open(WidgetLink.Search)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(R.drawable.widget_ic_search, 18.dp, WidgetInk.ink)
        Spacer(GlanceModifier.width(9.dp))
        Box(GlanceModifier.defaultWeight()) {
            Label(context.getString(R.string.widget_search), 15.sp, WidgetInk.ink)
        }
        if (showsMark) TaraMark(20.dp)
    }
}

/** "Add essentials" in the accent's capsule, over an empty essentials widget. */
@Composable
internal fun AddEssentialsLabel() {
    val context = LocalContext.current
    Row(
        modifier = GlanceModifier
            .height(34.dp)
            .background(ImageProvider(R.drawable.widget_capsule), colorFilter = ColorFilter.tint(WidgetInk.accent))
            .padding(horizontal = 14.dp)
            .clickable(open(WidgetLink.Essentials)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(R.drawable.widget_ic_plus, 14.dp, WidgetInk.onAccent)
        Spacer(GlanceModifier.width(6.dp))
        Label(context.getString(R.string.widget_add_essentials), 13.sp, WidgetInk.onAccent, FontWeight.Bold)
    }
}

/** Placeholder tiles in [rows], with [overlay] over them. */
@Composable
internal fun GhostTiles(rows: List<Int>, height: Dp, overlay: @Composable () -> Unit) {
    Box(GlanceModifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        Column(GlanceModifier.fillMaxSize()) {
            rows.forEachIndexed { index, count ->
                if (index > 0) Spacer(GlanceModifier.height(TileGap))
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    repeat(count) { column ->
                        if (column > 0) Spacer(GlanceModifier.width(TileGap))
                        Box(GlanceModifier.defaultWeight().fillMaxHeight().tile()) {}
                    }
                }
            }
        }
        overlay()
    }
}

/** A space's picture or Zen icon, tinted when it is one of Zen's line icons. */
@Composable
internal fun SpaceIcon(space: WidgetData.Space, size: Dp) {
    val context = LocalContext.current
    val provider = iconImage(context, space.iconFile) ?: return
    Image(
        provider = provider,
        contentDescription = null,
        modifier = GlanceModifier.size(size),
        contentScale = ContentScale.Fit,
        colorFilter = if (space.tintsIcon) ColorFilter.tint(WidgetInk.onSpace(space.isDark)) else null,
    )
}

/**
 * A space's gradient on its ground, filling the box it is put in. A space
 * without colours gets the tab switcher's fog (iOS `NebelwaldCard`), a
 * resource so the launcher picks its light or dark picture itself.
 */
@Composable
internal fun SpaceBackdrop(space: WidgetData.Space) {
    val context = LocalContext.current
    Box(GlanceModifier.fillMaxSize().background(WidgetInk.spaceGround)) {
        val backdrop = iconImage(context, space.backdropFile)
            ?: ImageProvider(R.drawable.widget_space_fog).takeIf { space.backdropFile == null }
        backdrop?.let {
            Image(provider = it, contentDescription = null, modifier = GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
    }
}
