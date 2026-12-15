package de.kjell.zencompanion.webapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.ui.screens.pageHost
import kotlin.math.min

/** 108 dp at the densest launchers' 4x. The launcher shows the middle two thirds. */
private const val CANVAS = 432

/** Fills what the launcher shows. */
private const val FULL = 72f / 108f

/** Stays inside the launcher's circle with its corners on. */
private const val INSET = 46f / 108f

/** Puts a maskable icon's safe circle (80%) on the launcher's (66 dp). */
private const val MASKABLE = 66f / 108f / 0.8f

/** The reader waits for this before they can add the page. */
private const val ICON_DEADLINE_MS = 6_000L

private const val LETTER_GROUND = 0xFF5F6368.toInt()

/** The first icon that loads, best first, then the site's favicon, then a letter. */
internal suspend fun loadHomeScreenIcon(app: WebApp): Bitmap =
    withinDeadline(ICON_DEADLINE_MS) { siteIcon(app) } ?: letterIcon(app)

private suspend fun siteIcon(app: WebApp): Bitmap? {
    for (icon in app.icons.take(3)) {
        FaviconLoader.icon(icon.url)?.let { return adaptiveIcon(it, icon.maskable) }
    }
    return FaviconLoader.image(app.startUrl, directURL = null)?.let { adaptiveIcon(it, maskable = false) }
}

/** The site's first letter, on its theme colour where it names one. */
private fun letterIcon(app: WebApp): Bitmap {
    val ground = app.themeColor ?: LETTER_GROUND
    val letter = pageHost(app.startUrl).orEmpty().removePrefix("www.").take(1).uppercase()
    val target = Bitmap.createBitmap(CANVAS, CANVAS, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(target)
    canvas.drawColor(ground)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (ColorUtils.calculateLuminance(ground) > 0.5) Color.BLACK else Color.WHITE
        textSize = CANVAS * 0.36f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    val baseline = (CANVAS - paint.ascent() - paint.descent()) / 2
    canvas.drawText(letter, CANVAS / 2f, baseline, paint)
    return target
}

/** [source] on an adaptive icon's canvas, so every launcher shape shows all of it. */
private fun adaptiveIcon(source: Bitmap, maskable: Boolean): Bitmap {
    val corners = listOf(
        source.getPixel(0, 0),
        source.getPixel(source.width - 1, 0),
        source.getPixel(0, source.height - 1),
        source.getPixel(source.width - 1, source.height - 1),
    )
    val fillsSquare = corners.all { Color.alpha(it) == 255 }
    val target = Bitmap.createBitmap(CANVAS, CANVAS, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(target)
    canvas.drawColor(if (fillsSquare) corners.first() else Color.WHITE)
    val share = when {
        maskable -> MASKABLE
        fillsSquare -> FULL
        else -> INSET
    }
    val scale = min(CANVAS * share / source.width, CANVAS * share / source.height)
    val width = source.width * scale
    val height = source.height * scale
    val left = (CANVAS - width) / 2
    val top = (CANVAS - height) / 2
    canvas.drawBitmap(
        source,
        null,
        RectF(left, top, left + width, top + height),
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
    )
    return target
}
