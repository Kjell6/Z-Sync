package de.kjell.zencompanion.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.AppRename
import de.kjell.zencompanion.data.CookieBannerMode
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.OnboardingOpening
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.sheets.title
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.Nebelwald
import de.kjell.zencompanion.ui.theme.NebelwaldBackground
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay

// region Page layout

/**
 * Everything hangs at the bottom: the picture takes the free space, then the
 * headline, then the controls. Without a picture the free space stays on top.
 */
@Composable
internal fun OnboardingPage(
    title: String,
    subtitle: String?,
    art: (@Composable () -> Unit)?,
    disclaimer: Boolean = false,
    controls: (@Composable () -> Unit)? = null,
) {
    val zen = LocalZenColors.current
    PictureOverText(
        minPictureHeight = if (art != null) 120.dp else 0.dp,
        picture = {
            Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { art?.invoke() }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = if (art != null) 28.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                color = zen.ink,
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Text(subtitle, color = zen.ink.copy(alpha = 0.62f), fontSize = 16.sp, lineHeight = 22.sp)
            }
            if (disclaimer) {
                Text(
                    stringResource(R.string.onboarding_zen_disclaimer),
                    color = zen.ink.copy(alpha = 0.7f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (controls != null) {
            Box(Modifier.fillMaxWidth().padding(top = 20.dp).padding(horizontal = 20.dp)) { controls() }
        }
    }
}

/**
 * [text] hangs at the bottom and [picture] gets the height it leaves free.
 * Where large type or a small screen leaves less than [minPictureHeight], the
 * whole page scrolls instead of cutting off what stands at its end.
 */
@Composable
private fun PictureOverText(
    minPictureHeight: Dp,
    picture: @Composable () -> Unit,
    text: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = constraints.maxHeight
        Layout(
            content = {
                // A drawing of the app, not text to read: it keeps its own sizes.
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f), picture)
                Column(content = text)
            },
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) { (pictureBox, textBox), constraints ->
            val width = constraints.maxWidth
            val below = textBox.measure(Constraints(minWidth = width, maxWidth = width))
            val above = pictureBox.measure(
                Constraints.fixed(width, (available - below.height).coerceAtLeast(minPictureHeight.roundToPx())),
            )
            layout(width, above.height + below.height) {
                above.place(0, 0)
                below.place(0, above.height)
            }
        }
    }
}

/**
 * Lays [content] out at its design size and scales it into the space it gets,
 * never above [maxScale].
 */
@Composable
internal fun FitScaled(width: Dp, height: Dp, maxScale: Float = 1f, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val scale = minOf(maxScale, maxWidth / width, maxHeight / height)
        Box(Modifier.requiredSize(width, height).graphicsLayer { scaleX = scale; scaleY = scale }) { content() }
    }
}

/** The main button at the bottom of a page. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OnboardingPrimaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    container: Color = LocalZenColors.current.accent,
    content: Color = LocalZenColors.current.paper,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

/** The second choice under the main button: its name alone. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OnboardingSecondaryButton(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp),
    ) {
        Text(
            text,
            color = LocalZenColors.current.ink.copy(alpha = 0.7f),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun OnboardingAsset(@DrawableRes id: Int, size: Dp, radius: Dp = size * 0.22f) {
    Image(
        painterResource(id),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(RoundedCornerShape(radius)),
    )
}

// endregion

// region Backdrops

/**
 * The browser's Nebelwald fog, turned up: soft sage and sand drifting slowly
 * over it, so the pages are not flat white. Plain colour, no glass to feed.
 */
@Composable
internal fun OnboardingBackdrop() {
    val zen = LocalZenColors.current
    val drift by rememberInfiniteTransition(label = "fog").animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(9000), RepeatMode.Reverse),
        label = "drift",
    )
    Box(Modifier.fillMaxSize()) {
        NebelwaldBackground()
        Canvas(Modifier.fillMaxSize().alpha(if (zen.isDark) 0.22f else 0.5f)) {
            val w = size.width
            fun lerp(a: Float, b: Float) = a + (b - a) * drift
            blob(Nebelwald.Fog, w * 0.62f, lerp(0.12f, -0.05f), lerp(0.0f, 0.08f))
            blob(Sage, w * 0.55f, lerp(0.85f, 1.0f), lerp(0.42f, 0.30f))
            blob(Sand, w * 0.5f, lerp(0.3f, 0.15f), lerp(0.62f, 0.70f))
            blob(Nebelwald.Fog, w * 0.6f, lerp(0.75f, 0.95f), lerp(0.92f, 1.02f))
            blob(Color.White, w * 0.45f, 0.5f, lerp(0.5f, 0.42f))
        }
    }
}

private fun DrawScope.blob(color: Color, radius: Float, x: Float, y: Float) {
    val center = Offset(size.width * x, size.height * y)
    drawCircle(
        Brush.radialGradient(
            0f to color,
            0.55f to color.copy(alpha = color.alpha * 0.6f),
            1f to color.copy(alpha = 0f),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

private val Sage = Color(0xFFA9C9B8)
private val Sand = Color(0xFFE8D5BF)
private val Deep = Color(0xFF1C3026)
private val Moss = Color(0xFF3A584A)
private val SageDeep = Color(0xFF5E806E)
private val FogDeep = Color(0xFF7C9C8A)
private val Mist = Color(0xFF8E9A95)

/** The welcome's own deeper, flowing fog. */
@Composable
internal fun WelcomeBackdrop(modifier: Modifier, flowing: Boolean) {
    val zen = LocalZenColors.current
    val t by rememberInfiniteTransition(label = "welcome").animateFloat(
        0f, (2 * PI * 8).toFloat(),
        infiniteRepeatable(tween(200_000, easing = LinearEasing)),
        label = "t",
    )
    val time = if (flowing) t else 0f
    val dark = zen.isDark
    Canvas(modifier.background(if (dark) Nebelwald.BaseDark else SageDeep)) {
        fun w(speed: Float, phase: Float, amount: Float) = sin(time * speed + phase) * amount
        val r = size.maxDimension * 0.55f
        if (dark) {
            blob(Deep, r, 0.3f + w(0.25f, 0f, 0.2f), 0.2f + w(0.3f, 1f, 0.08f))
            blob(Nebelwald.Accent.copy(alpha = 0.7f), r * 0.8f, 0.55f + w(0.28f, 2f, 0.2f), 0.4f + w(0.35f, 3f, 0.1f))
            blob(Deep, r, 0.7f + w(0.33f, 6f, 0.2f), 0.75f + w(0.25f, 7f, 0.1f))
            blob(Nebelwald.Fog.copy(alpha = 0.4f), r * 0.7f, 0.2f + w(0.3f, 5f, 0.15f), 0.85f)
        } else {
            blob(FogDeep, r, 0.2f + w(0.25f, 0f, 0.22f), 0.1f + w(0.3f, 1f, 0.1f))
            blob(FogDeep, r * 0.9f, 0.55f + w(0.28f, 2f, 0.2f), 0.35f + w(0.35f, 3f, 0.12f))
            blob(Mist, r * 0.9f, 0.15f + w(0.33f, 6f, 0.2f), 0.68f + w(0.25f, 7f, 0.1f))
            blob(Moss, r, 0.85f + w(0.3f, 4f, 0.12f), 0.72f + w(0.35f, 8f, 0.1f))
            blob(Moss.copy(alpha = 0.8f), r, 0.4f + w(0.25f, 9f, 0.22f), 1.05f)
        }
    }
}

// endregion

// region Welcome

/**
 * The welcome: the two rings of the app's mark draw themselves, both at
 * once, one each way round. Then the title, the progress and the button
 * come in. A tap on the mark draws it again.
 */
@Composable
internal fun WelcomeIntro(
    opening: OnboardingOpening,
    animated: Boolean,
    onOpenChangelog: () -> Unit,
    onReady: () -> Unit,
) {
    val draw = remember { Animatable(if (animated) 0f else 1f) }
    var settled by remember { mutableStateOf(!animated) }
    var replays by remember { mutableIntStateOf(0) }
    val reduceMotion = rememberReducedMotion()
    LaunchedEffect(replays) {
        // Coming back to the page, or with motion turned off: drawn at once.
        if (replays == 0 && (!animated || reduceMotion)) {
            draw.snapTo(1f)
            settled = true
            onReady()
            return@LaunchedEffect
        }
        // A tap on the mark redraws only the mark.
        val withTitle = replays == 0
        draw.snapTo(0f)
        delay(300)
        draw.animateTo(1f, tween(1600, easing = { t -> if (t < 0.5f) 2 * t * t else 1 - (-2 * t + 2).pow(2) / 2 }))
        if (withTitle) {
            settled = true
            onReady()
        }
    }
    val titleIn by animateFloatAsState(if (settled) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 60f), label = "title")
    val text = Modifier.graphicsLayer {
        alpha = titleIn.coerceIn(0f, 1f)
        translationY = (1f - titleIn) * 16.dp.toPx()
    }
    val mark = Modifier
        .clearAndSetSemantics {}
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
            // Only once the page is complete: before that a tap would cancel
            // the drawing that brings in the button.
            if (settled) replays++
        }
    when (opening) {
        OnboardingOpening.WELCOME -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val markSize = minOf(290.dp, maxHeight * 0.52f, maxWidth * 0.72f)
            Box(
                Modifier
                    .offset(x = (maxWidth - markSize) / 2, y = maxHeight * 0.42f - markSize / 2)
                    .size(markSize)
                    .then(mark),
            ) {
                DrawnMark(draw.value)
            }
            WelcomeTitle(
                stringResource(R.string.onboarding_welcome_title),
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 36.dp).then(text),
            )
        }
        // For a reader who had the app before: what it is called now, and where
        // to read what changed. The mark takes what the text leaves free,
        // so a long name or large type only makes it smaller.
        OnboardingOpening.UPDATE -> PictureOverText(
            minPictureHeight = 120.dp,
            picture = {
                BoxWithConstraints(contentAlignment = Alignment.Center) {
                    Box(Modifier.size(minOf(290.dp, maxHeight * 0.8f, maxWidth * 0.72f)).then(mark)) { DrawnMark(draw.value) }
                }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 28.dp).then(text),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WelcomeTitle(stringResource(R.string.onboarding_update_title, AppRename.NEW_NAME))
                TextButton(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = onOpenChangelog,
                    enabled = settled,
                    colors = ButtonDefaults.textButtonColors(contentColor = WelcomeInk, disabledContentColor = WelcomeInk),
                ) {
                    Text(stringResource(R.string.onboarding_update_changelog), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.padding(start = 6.dp).size(15.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        color = WelcomeInk,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = modifier.semantics { heading() },
    )
}

/** The mark, measured on the 1024-point app icon: two equal ellipses, the right one in front with a gap around it. */
@Composable
private fun DrawnMark(progress: Float) {
    Canvas(Modifier.fillMaxSize()) {
        if (progress <= 0f) return@Canvas
        val k = size.width / 1024f
        val left = ring(Offset(425f * k, 508f * k), 237f * k, 354f * k, start = 90f, sweep = 360f, progress)
        val right = ring(Offset(598f * k, 513f * k), 237f * k, 354f * k, start = -90f, sweep = -360f, progress)
        val line = Stroke(width = 80f * k, cap = StrokeCap.Round)
        val gap = Stroke(width = 112f * k, cap = StrokeCap.Round)
        val fill = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), WelcomeInk))
        // A soft drop under the mark: Material's elevation, not glass.
        translate(top = 3.dp.toPx()) {
            drawPath(left, Color.Black.copy(alpha = 0.08f), style = line)
            drawPath(right, Color.Black.copy(alpha = 0.08f), style = line)
        }
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), Paint())
            drawPath(left, fill, style = line)
            drawPath(right, Color.Black, style = gap, blendMode = BlendMode.Clear)
            drawPath(right, fill, style = line)
            canvas.restore()
        }
    }
}

private fun ring(center: Offset, rx: Float, ry: Float, start: Float, sweep: Float, progress: Float): Path {
    val full = Path().apply {
        arcTo(Rect(center.x - rx, center.y - ry, center.x + rx, center.y + ry), start, sweep * 0.9999f, forceMoveTo = true)
    }
    val measure = PathMeasure().apply { setPath(full, false) }
    return Path().also { measure.getSegment(0f, measure.length * progress, it, true) }
}

// endregion

// region Choices

private val Outer = 24.dp
private val Inner = 6.dp
private val Picked = 30.dp

/** From this font scale on, what stood side by side goes one under the other. */
private const val LARGE_TYPE = 1.3f

/**
 * One item of an M3 Expressive segmented list: the group's outer corners
 * round, the inner ones tight, two dp between items. The picked one turns
 * solid and rounds right off, like a selected item in Android 16 Settings.
 */
@Composable
internal fun SegmentedChoice(
    index: Int,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    minHeight: Dp,
    leading: (@Composable (Color) -> Unit)? = null,
    title: String,
    supporting: String? = null,
    trailingText: String? = null,
    radio: Boolean = true,
) {
    val zen = LocalZenColors.current
    // Large type: names take two lines, and the hint goes under its name.
    val large = LocalDensity.current.fontScale > LARGE_TYPE
    val hint = supporting ?: trailingText.takeIf { large }
    val springy = spring<Dp>(dampingRatio = 0.6f, stiffness = 500f)
    val top by animateDpAsState(if (selected) Picked else if (index == 0) Outer else Inner, springy, label = "top")
    val bottom by animateDpAsState(if (selected) Picked else if (index == count - 1) Outer else Inner, springy, label = "bottom")
    val container by animateColorAsState(if (selected) zen.accent else zen.cell, tween(220), label = "container")
    val ink by animateColorAsState(if (selected) zen.paper else zen.ink, tween(220), label = "ink")
    Surface(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(topStart = top.coerceAtLeast(0.dp), topEnd = top.coerceAtLeast(0.dp), bottomStart = bottom.coerceAtLeast(0.dp), bottomEnd = bottom.coerceAtLeast(0.dp)),
        color = container,
        contentColor = ink,
        modifier = Modifier.fillMaxWidth().heightIn(min = minHeight).semantics { role = Role.RadioButton },
    ) {
        Row(
            Modifier.padding(start = if (leading != null) 14.dp else 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (leading != null) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading(ink) }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (hint != null) {
                    Text(hint, fontSize = 14.sp, color = ink.copy(alpha = 0.62f))
                }
            }
            if (trailingText != null && !large) {
                Text(trailingText, fontSize = 13.sp, color = ink.copy(alpha = 0.65f), modifier = Modifier.padding(end = 8.dp))
            }
            if (radio) {
                RadioButton(
                    selected = selected,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = zen.paper, unselectedColor = zen.ink.copy(alpha = 0.35f)),
                )
            }
        }
    }
}

@Composable
private fun SegmentedColumn(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
}

private data class EngineChoice(val engine: SearchEngine, @DrawableRes val logo: Int, val detail: Int)

private val Engines = listOf(
    EngineChoice(SearchEngine.DUCKDUCKGO, R.drawable.onboarding_engine_duckduckgo, R.string.onboarding_search_detail_duckduckgo),
    EngineChoice(SearchEngine.GOOGLE, R.drawable.onboarding_engine_google, R.string.onboarding_search_detail_google),
    EngineChoice(SearchEngine.ECOSIA, R.drawable.onboarding_engine_ecosia, R.string.onboarding_search_detail_ecosia),
    EngineChoice(SearchEngine.BRAVE, R.drawable.onboarding_engine_brave, R.string.onboarding_search_detail_brave),
    EngineChoice(SearchEngine.BING, R.drawable.onboarding_engine_bing, R.string.onboarding_search_detail_bing),
)

/** [own]: the reader's own engine, when that is what they search with today. */
@Composable
internal fun SearchEngineChoices(selection: String, own: SearchEngine?, onSelect: (String) -> Unit) {
    val count = Engines.size + if (own != null) 1 else 0
    // One card more has to fit the same screen.
    val height = if (own != null) 58.dp else 68.dp
    SegmentedColumn {
        Engines.forEachIndexed { index, choice ->
            SegmentedChoice(
                index = index,
                count = count,
                selected = selection == choice.engine.id,
                onClick = { onSelect(choice.engine.id) },
                minHeight = height,
                leading = { OnboardingAsset(choice.logo, 34.dp, 9.dp) },
                title = choice.engine.displayName,
                supporting = stringResource(choice.detail),
            )
        }
        if (own != null) {
            SegmentedChoice(
                index = count - 1,
                count = count,
                selected = selection == own.id,
                onClick = { onSelect(own.id) },
                minHeight = height,
                leading = { ink ->
                    Favicon(urlString = own.searchURL(""), size = 34.dp) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = ink, modifier = Modifier.align(Alignment.Center).size(20.dp))
                    }
                },
                title = own.displayName,
                supporting = stringResource(R.string.onboarding_search_detail_own),
            )
        }
    }
}

/**
 * A row of M3 Expressive connected toggle buttons: one picked, the picked one
 * filled and fully round, the others squared off where they meet.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun <T> ConnectedChoices(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    container: Color,
    height: Dp = 48.dp,
) {
    val zen = LocalZenColors.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, option ->
            ToggleButton(
                checked = selected == option,
                onCheckedChange = { onSelect(option) },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(
                    containerColor = container,
                    contentColor = zen.ink,
                    checkedContainerColor = zen.accent,
                    checkedContentColor = zen.paper,
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f).heightIn(min = height).semantics { role = Role.RadioButton },
            ) {
                // Large type: the label shrinks to its button, never loses its end.
                Text(
                    label(option),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 16.sp),
                )
            }
        }
    }
}

/** Ads and trackers on one switch, then the cookie-banner choice, on one card. */
@Composable
internal fun PrivacyControls(
    blockAds: Boolean,
    onBlockAds: (Boolean) -> Unit,
    cookies: CookieBannerMode,
    onCookies: (CookieBannerMode) -> Unit,
) {
    val zen = LocalZenColors.current
    Surface(shape = RoundedCornerShape(28.dp), color = zen.cell, contentColor = zen.ink, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = blockAds, role = Role.Switch, onValueChange = onBlockAds)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.onboarding_privacy_block), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(
                    checked = blockAds,
                    onCheckedChange = null,
                    thumbContent = if (blockAds) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                    } else {
                        null
                    },
                )
            }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = zen.separator)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.onboarding_privacy_cookie_banners),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                ConnectedChoices(
                    options = listOf(CookieBannerMode.OFF, CookieBannerMode.DECLINE, CookieBannerMode.ACCEPT),
                    selected = cookies,
                    label = { stringResource(it.title) },
                    onSelect = onCookies,
                    container = zen.lift,
                )
            }
        }
    }
}

@Composable
internal fun KeptPageLifetime.onboardingTitle(): String = stringResource(
    when (this) {
        KeptPageLifetime.TWELVE_HOURS -> R.string.onboarding_archive_twelve_hours
        KeptPageLifetime.DAY -> R.string.onboarding_archive_twenty_four_hours
        KeptPageLifetime.THREE_DAYS -> R.string.onboarding_archive_three_days
        KeptPageLifetime.WEEK -> R.string.onboarding_archive_week
        KeptPageLifetime.MONTH -> R.string.onboarding_archive_month
        KeptPageLifetime.NEVER -> R.string.onboarding_archive_never
    },
)

/** Six choices as two connected rows of three. */
@Composable
internal fun ArchiveChoices(selection: KeptPageLifetime, onSelect: (KeptPageLifetime) -> Unit) {
    val zen = LocalZenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KeptPageLifetime.entries.chunked(3).forEach { row ->
            ConnectedChoices(
                options = row,
                selected = selection,
                label = { it.onboardingTitle() },
                onSelect = onSelect,
                container = zen.cell,
                height = 52.dp,
            )
        }
    }
}

@Composable
internal fun StartChoices(selection: LaunchDestination, showsSpaces: Boolean, onSelect: (LaunchDestination) -> Unit) {
    val options = LaunchDestination.entries.filter { showsSpaces || it != LaunchDestination.SPACES }
    SegmentedColumn {
        options.forEachIndexed { index, destination ->
            SegmentedChoice(
                index = index,
                count = options.size,
                selected = selection == destination,
                onClick = { onSelect(destination) },
                minHeight = 56.dp,
                leading = { ink ->
                    when (destination) {
                        LaunchDestination.TABS -> DeckGlyph(ink)
                        else -> Icon(
                            when (destination) {
                                LaunchDestination.SEARCH -> Icons.Rounded.Search
                                LaunchDestination.LAST_TAB -> Icons.Rounded.History
                                else -> Icons.Rounded.Laptop
                            },
                            contentDescription = null,
                            tint = ink.copy(alpha = 0.8f),
                        )
                    }
                },
                title = stringResource(
                    when (destination) {
                        LaunchDestination.SEARCH -> R.string.settings_launch_destination_search
                        LaunchDestination.TABS -> R.string.settings_launch_destination_tabs
                        LaunchDestination.LAST_TAB -> R.string.settings_launch_destination_last_tab
                        LaunchDestination.SPACES -> R.string.onboarding_start_zen_spaces
                    },
                ),
            )
        }
    }
}

/** The tab switcher's deck: three cards fanned to the right. */
@Composable
private fun DeckGlyph(tint: Color) {
    Canvas(Modifier.size(28.dp)) {
        val w = 12.dp.toPx()
        val h = 20.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
        listOf(Triple(-7f, 0.82f, 0.3f), Triple(-3f, 0.91f, 0.55f), Triple(3f, 1f, 1f)).forEach { (dx, s, a) ->
            val cw = w * s
            val ch = h * s
            drawRoundRect(
                tint.copy(alpha = a),
                topLeft = Offset(center.x - cw / 2 + dx.dp.toPx(), center.y - ch / 2),
                size = Size(cw, ch),
                cornerRadius = r,
            )
        }
    }
}

internal enum class OnboardingFeature(val title: Int, val hint: Int) {
    PEEK(R.string.onboarding_more_peek, R.string.onboarding_more_peek_hint),
    BOOKMARKS(R.string.onboarding_more_bookmarks, R.string.onboarding_more_bookmarks_hint),
    ESSENTIALS(R.string.onboarding_more_essentials, R.string.onboarding_more_essentials_hint),
    GESTURES(R.string.onboarding_more_gestures, R.string.onboarding_more_gestures_hint),
}

@Composable
internal fun MoreChoices(selection: OnboardingFeature, onSelect: (OnboardingFeature) -> Unit) {
    SegmentedColumn {
        OnboardingFeature.entries.forEachIndexed { index, feature ->
            SegmentedChoice(
                index = index,
                count = OnboardingFeature.entries.size,
                selected = selection == feature,
                onClick = { onSelect(feature) },
                minHeight = 50.dp,
                title = stringResource(feature.title),
                trailingText = stringResource(feature.hint),
                radio = false,
            )
        }
    }
}

// endregion
