package de.kjell.zencompanion.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import de.kjell.zencompanion.data.SearchEssential
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.components.ZenThemeDotColor
import de.kjell.zencompanion.ui.components.assetName
import de.kjell.zencompanion.ui.components.calcOpacity
import de.kjell.zencompanion.ui.components.dataUrlBytes
import de.kjell.zencompanion.ui.components.embeddedRasterBytes
import de.kjell.zencompanion.ui.components.emojiFromDataUrl
import de.kjell.zencompanion.ui.components.gradientBrushesFor
import de.kjell.zencompanion.ui.components.zenDotColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Hands the widgets what they show (iOS `WidgetPublisher`): the search
 * essentials and the spaces, with their icons and backdrops drawn to files,
 * then redraws every placed widget. Called whenever any of it may have
 * changed; does nothing when it has not.
 */
object WidgetPublisher {
    /** The icon size the tiles are drawn at, in pixels. */
    private const val ICON_PX = 144
    /** The space backdrop, drawn square and stretched over the card. */
    private const val BACKDROP_PX = 256

    private val lock = Mutex()
    private var lastKey: String? = null
    /** The last redraw did not reach every widget: the next call tries again. */
    private var redrawPending = false

    suspend fun update(
        context: Context,
        essentials: List<SearchEssential>,
        signedIn: Boolean,
        spaces: List<ZenSpaces.ZenSpace>,
    ) = lock.withLock {
        val app = context.applicationContext
        val shownSpaces = if (signedIn) spaces else emptyList()
        val key = key(essentials, signedIn, shownSpaces)
        if (key == lastKey) {
            if (redrawPending) redraw(app)
            return@withLock
        }
        val icons = WidgetData.iconsDirectory(app)
        val data = withContext(Dispatchers.IO) {
            icons.mkdirs()
            val tiles = essentials.map { essential(app, icons, it) }
            val cards = shownSpaces.map { space(app, icons, it) }
            WidgetData(tiles, signedIn, cards)
        }
        // Written, noted and redrawn as one: a newer change cancelling this
        // one halfway would leave `lastKey` describing something else than
        // the file.
        withContext(NonCancellable) {
            val saved = withContext(Dispatchers.IO) {
                runCatching { WidgetData.save(app, data) }.isSuccess.also { saved ->
                    if (!saved) return@also
                    val keep = (data.essentials.mapNotNull { it.iconFile } +
                        data.spaces.flatMap { listOfNotNull(it.iconFile, it.backdropFile) }).toSet()
                    icons.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
                }
            }
            // Not saved (a full phone): the widgets keep what they show, and
            // the next change tries again.
            if (!saved) return@withContext
            lastKey = key
            redraw(app)
        }
    }

    private suspend fun redraw(context: Context) = withContext(NonCancellable) {
        redrawPending = !TaraWidgets.updateAll(context)
    }

    internal fun key(essentials: List<SearchEssential>, signedIn: Boolean, spaces: List<ZenSpaces.ZenSpace>): String {
        val tiles = essentials.joinToString("\n") {
            "${it.id}|${it.url}|${it.title}|${it.tab?.icon.orEmpty()}|${it.tab?.iconURL.orEmpty()}|${it.tab?.hasStaticIcon}"
        }
        val cards = spaces.joinToString("\n") { space ->
            val dots = space.theme?.dots.orEmpty().joinToString(",") { "${it.color.hexString}:${it.isCustom}:${it.isPrimary}" }
            "${space.id}|${space.name}|${space.icon.orEmpty()}|$dots|${space.theme?.opacity}|${space.theme?.isDarkTheme}"
        }
        return "$tiles#$signedIn#$cards"
    }

    // ---- Essentials ---------------------------------------------------------

    private suspend fun essential(context: Context, dir: File, essential: SearchEssential): WidgetData.Essential {
        val tab = essential.tab
        var tints = false
        val bitmap: Bitmap? = if (tab != null && tab.hasStaticIcon == true && !tab.icon.isNullOrBlank()) {
            val drawn = zenIcon(context, tab.icon)
            tints = drawn?.second == true
            drawn?.first
        } else {
            FaviconLoader.image(
                pageURL = essential.url,
                directURL = tab?.iconURL,
                dataURL = tab?.icon?.trim()?.takeIf { it.startsWith("data:image/") },
            )
        }
        val file = bitmap?.let { write(dir, "e_", it) }
        return WidgetData.Essential(
            id = essential.id,
            url = essential.url,
            title = essential.title,
            iconFile = file,
            tintsIcon = tints && file != null,
            letter = essential.initial,
        )
    }

    // ---- Spaces -------------------------------------------------------------

    private fun space(context: Context, dir: File, space: ZenSpaces.ZenSpace): WidgetData.Space {
        val icon = space.icon?.takeIf { it.isNotBlank() }?.let { zenIcon(context, it) }
        val iconFile = icon?.first?.let { write(dir, "s_", it) }
        val theme = space.theme
        val isDark = theme?.isDarkTheme
        val backdropFile = backdrop(theme, darken = isDark == true)?.let { write(dir, "b_", it) }
        return WidgetData.Space(
            id = space.id,
            name = space.name,
            iconFile = iconFile,
            tintsIcon = icon?.second == true && iconFile != null,
            backdropFile = backdropFile,
            isDark = isDark,
        )
    }

    /**
     * The space's gradient as the app draws it over the space ground, at the
     * theme's own strength; transparent where the ground shows through.
     */
    private fun backdrop(theme: ZenSpaces.ZenSpaceTheme?, darken: Boolean): Bitmap? {
        val dots = theme?.dots.orEmpty().map {
            ZenThemeDotColor(color = zenDotColor(it.color, darken), isCustom = it.isCustom, isPrimary = it.isPrimary)
        }
        val alpha = calcOpacity(theme)
        if (dots.isEmpty() || alpha <= 0f) return null
        val side = BACKDROP_PX.toFloat()
        val layer = ImageBitmap(BACKDROP_PX, BACKDROP_PX)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(layer), Size(side, side)) {
            for ((brush, blend) in gradientBrushesFor(dots, side, side)) {
                drawRect(brush = brush, blendMode = blend)
            }
        }
        val out = Bitmap.createBitmap(BACKDROP_PX, BACKDROP_PX, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(layer.asAndroidBitmap(), 0f, 0f, Paint().apply { this.alpha = (alpha * 255).toInt() })
        return out
    }

    // ---- Icons --------------------------------------------------------------

    /**
     * One of Zen's icons as the app shows it (`ZenIconView`): an emoji, a
     * picture in a data URL, or one of Zen's line icons. The flag says the
     * picture is a black line icon the widget tints to its ink.
     */
    private fun zenIcon(context: Context, raw: String): Pair<Bitmap, Boolean>? {
        val clean = raw.trim()
        emojiFromDataUrl(clean)?.let { return emoji(it) to false }
        if (clean.startsWith("data:")) {
            val bytes = dataUrlBytes(clean) ?: return null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: embeddedRasterBytes(bytes)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            return bitmap?.let { it to false }
        }
        val name = assetName(clean)
        val resId = name?.let { context.resources.getIdentifier(it, "drawable", context.packageName) } ?: 0
        if (resId != 0) {
            val drawable = ContextCompat.getDrawable(context, resId)?.mutate() ?: return null
            val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            drawable.setTint(android.graphics.Color.BLACK)
            drawable.setBounds(0, 0, ICON_PX, ICON_PX)
            drawable.draw(Canvas(bitmap))
            return bitmap to true
        }
        if (!clean.startsWith("http") && !clean.startsWith("chrome:") && !clean.startsWith("file:")) {
            return emoji(clean) to false
        }
        return null
    }

    private fun emoji(text: String): Bitmap {
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = ICON_PX * 0.78f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT
        }
        val y = ICON_PX / 2f - (paint.descent() + paint.ascent()) / 2f
        Canvas(bitmap).drawText(text, ICON_PX / 2f, y, paint)
        return bitmap
    }

    /**
     * Named after the picture itself, so a file the widgets still show is
     * never overwritten with another picture: a write that fails later on
     * leaves everything they point at as it was.
     */
    private fun write(dir: File, prefix: String, bitmap: Bitmap): String? = runCatching {
        val png = ByteArrayOutputStream()
            .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()
        val file = File(dir, prefix + hash(png) + ".png")
        if (!file.exists()) {
            val temp = File(dir, file.name + ".tmp")
            temp.writeBytes(png)
            if (!temp.renameTo(file)) throw IOException("Could not write ${file.name}")
        }
        file.name
    }.getOrNull()

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes)
            .joinToString("") { "%02x".format(it) }
            .take(16)
}
