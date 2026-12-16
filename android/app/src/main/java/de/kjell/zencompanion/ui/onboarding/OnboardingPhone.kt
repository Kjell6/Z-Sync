package de.kjell.zencompanion.ui.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardBackspace
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.ui.components.EyesIcons
import de.kjell.zencompanion.ui.screens.PageDeckGeometry
import de.kjell.zencompanion.ui.theme.ChromeDark
import de.kjell.zencompanion.ui.theme.ChromeLight
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.NebelwaldBackground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The previews' screen: wider and less tall than a phone, so the scenes read at a small size. */
private const val W = 400f
private const val H = 620f
private const val ScreenCorner = 44f
/** The spaces and bookmarks drawers move the browser this far aside (`SpacesDrawer.WidthShare`). */
private const val Travel = W * 0.88f

/** An iOS-style spring by response and damping, so the timings match the iPhone's scenes. */
private fun sp(response: Float, damping: Float): AnimationSpec<Float> =
    spring(dampingRatio = damping, stiffness = (2 * PI / response).pow(2).toFloat())

private val Quick = sp(0.42f, 0.9f)
private val Step = sp(0.5f, 0.88f)
private val Shrink = sp(0.6f, 0.88f)
private val Slide = sp(0.6f, 0.92f)

private typealias Anim = Animatable<Float, AnimationVector1D>

private fun CoroutineScope.go(a: Anim, to: Float, spec: AnimationSpec<Float>) = launch { a.animateTo(to, spec) }

/** A phone screen without the phone: the scene at its design size, rounded like the display, scaled into its space. */
@Composable
private fun MockScreen(content: @Composable () -> Unit) {
    FitScaled(W.dp, H.dp) {
        val shape = RoundedCornerShape(ScreenCorner.dp)
        Box(
            Modifier
                .fillMaxSize()
                .shadow(16.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.3f))
                .clip(shape),
        ) { content() }
    }
}

// region Pages

@Composable
private fun AuroraPicture(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF050A21), Color(0xFF0A2438), Color(0xFF14404A))))
        listOf(0.08f to 0.12f, 0.22f to 0.30f, 0.35f to 0.08f, 0.52f to 0.20f, 0.66f to 0.06f, 0.81f to 0.24f, 0.93f to 0.10f, 0.44f to 0.38f, 0.12f to 0.46f)
            .forEach { (x, y) -> drawCircle(Color.White.copy(alpha = 0.8f), radius = max(1f, w * 0.004f), center = Offset(x * w, y * h)) }
        fun band(color: Color, bw: Float, bh: Float, x: Float, y: Float, angle: Float, alpha: Float) {
            val c = Offset(w / 2 + x, h / 2 + y)
            rotate(angle, c) {
                drawOval(
                    Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)), center = c, radius = bw / 2),
                    topLeft = Offset(c.x - bw / 2, c.y - bh / 2),
                    size = Size(bw, bh),
                )
            }
        }
        band(Color(0xFF5CF59E), w * 1.0f, h * 0.4f, -w * 0.1f, -h * 0.02f, -16f, 0.9f)
        band(Color(0xFF47DBC7), w * 0.75f, h * 0.3f, w * 0.24f, -h * 0.16f, -26f, 0.75f)
        band(Color(0xFFA36BF5), w * 0.7f, h * 0.24f, w * 0.18f, -h * 0.3f, -12f, 0.55f)
        val ridge = Path().apply {
            moveTo(0f, h * 0.78f); lineTo(w * 0.18f, h * 0.66f); lineTo(w * 0.30f, h * 0.72f); lineTo(w * 0.48f, h * 0.58f)
            lineTo(w * 0.62f, h * 0.70f); lineTo(w * 0.80f, h * 0.62f); lineTo(w, h * 0.74f); lineTo(w, h); lineTo(0f, h); close()
        }
        drawPath(ridge, Color(0xFF030812))
    }
}

/** The top of the article, as wide as [width]: it fills the box it stands in. */
@Composable
internal fun ArticleTop(width: Dp) {
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(
            Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .requiredSize(W.dp, H.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width / W.dp
                    scaleY = scaleX
                },
        ) { AuroraArticle() }
    }
}

/** The travel article the previews browse. */
@Composable
internal fun AuroraArticle(linkHighlighted: Boolean = false) {
    val highlight by animateFloatAsState(if (linkHighlighted) 1f else 0f, tween(250), label = "link")
    Column(Modifier.fillMaxSize().background(Color.White)) {
        AuroraPicture(Modifier.fillMaxWidth().height(180.dp))
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("ICELAND GUIDE", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = Color(0xFF737373))
            Text("Chasing the northern lights", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 31.sp, lineHeight = 36.sp, color = Color(0xFF1A1A1A))
            TextLines(listOf(342.dp, 320.dp, 330.dp), 10.dp)
            Text(
                "Þingvellir National Park",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 19.sp,
                textDecoration = TextDecoration.Underline,
                color = Color(0xFF1F5CB3),
                modifier = Modifier
                    .offset(x = (-4).dp)
                    .background(Color(0xFF3B82F6).copy(alpha = 0.15f * highlight), RoundedCornerShape(6.dp))
                    .padding(horizontal = 4.dp),
            )
            TextLines(listOf(330.dp, 300.dp, 342.dp, 210.dp, 320.dp, 280.dp), 10.dp)
        }
    }
}

@Composable
private fun VideoPage() {
    Column(Modifier.fillMaxSize().background(Color.White), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.padding(horizontal = 20.dp).padding(top = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OnboardingAsset(R.drawable.onboarding_fav_youtube, 30.dp, 6.dp)
            Text("YouTube", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A), modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xFF1A1A1A))
        }
        Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
            AuroraPicture(Modifier.fillMaxSize())
            Box(Modifier.size(60.dp, 42.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
        }
        Text("Iceland in 4K: a night under the aurora", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1A1A1A), modifier = Modifier.padding(horizontal = 20.dp))
        Box(Modifier.padding(horizontal = 20.dp)) { TextLines(listOf(220.dp), 10.dp) }
        Box(Modifier.fillMaxWidth().height(220.dp).background(Brush.linearGradient(listOf(Color(0xFF4085B8), Color(0xFF294D7A)))))
    }
}

@Composable
private fun CodePage() {
    Column(Modifier.fillMaxSize().background(Color.White).padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.padding(top = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OnboardingAsset(R.drawable.onboarding_fav_github, 30.dp, 15.dp)
            Text("aurora-forecast", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1A1A1A))
        }
        TextLines(listOf(300.dp, 240.dp), 10.dp)
        repeat(6) { index ->
            Row(Modifier.height(30.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (index < 2) Icons.Rounded.Folder else Icons.Outlined.Description, contentDescription = null, tint = Color(0xFF548CD9), modifier = Modifier.size(20.dp))
                Box(Modifier.width((120 + index * 17 % 90).dp).height(10.dp).background(Color.Black.copy(alpha = 0.12f), CircleShape))
            }
        }
    }
}

// endregion

// region Browser

private val Titles = listOf(
    "Northern lights" to R.drawable.onboarding_fav_wikipedia,
    "YouTube" to R.drawable.onboarding_fav_youtube,
    "GitHub" to R.drawable.onboarding_fav_github,
)

/**
 * Three open pages, from the page itself to the tab switcher's deck, laid out
 * with the app's own [PageDeckGeometry], under the Android chrome: the
 * address bar on its strip over the dock, which turns into the overview's
 * round buttons.
 */
@Composable
private fun BrowserScene(
    swipe: Float,
    deck: Float,
    focus: Float,
    contentOrder: List<Int> = listOf(0, 1, 2),
    domains: List<String> = listOf("aurora-guide.com", "youtube.com"),
    newPageAfter: Boolean = false,
    newPage: Float = 1f,
    linkHighlighted: Boolean = false,
    chromeAway: Float = 0f,
) {
    val count = if (newPageAfter) 3 + newPage else 3f
    val geometry = remember(count) {
        PageDeckGeometry(Size(W, H), count.toInt().coerceAtLeast(1), bottomBand = 0f, topBand = 0f, density = 1f)
    }
    Box(Modifier.requiredSize(W.dp, H.dp)) {
        NebelwaldBackground()
        repeat(if (newPageAfter) 4 else 3) { index ->
            val i = index.toFloat()
            val card = geometry.frame(i, focus, count)
            val pageX = (i - swipe) * (W + 12f)
            val scale = 1f + (card.width / W - 1f) * deck
            val x = W / 2 + pageX + (card.center.x - W / 2 - pageX) * deck
            val y = H / 2 + (card.center.y - H / 2) * deck
            if (index < 3) {
                Box(
                    Modifier
                        .requiredSize(W.dp, H.dp)
                        .graphicsLayer {
                            translationX = (x - W / 2).dp.toPx()
                            translationY = (y - H / 2).dp.toPx()
                            scaleX = scale
                            scaleY = scale
                            shape = RoundedCornerShape((40f * deck).coerceAtLeast(0f).dp)
                            clip = true
                            shadowElevation = (14f * deck).coerceAtLeast(0f).dp.toPx()
                        },
                ) {
                    when (contentOrder[index]) {
                        0 -> AuroraArticle(linkHighlighted)
                        1 -> VideoPage()
                        else -> CodePage()
                    }
                }
                val headerAlpha = deck * max(0f, 1f - abs(i - focus))
                if (headerAlpha > 0.01f) {
                    val (title, icon) = Titles[contentOrder[index]]
                    Row(
                        Modifier
                            .offset(x = (x - card.width / 2).dp, y = (y - card.height / 2 - 32f).dp)
                            .requiredWidth(160.dp)
                            .graphicsLayer { alpha = headerAlpha },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OnboardingAsset(icon, 20.dp, 5.dp)
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LocalZenColors.current.ink, maxLines = 1)
                    }
                }
            } else {
                // The new tab: empty, it wears the switcher's fog.
                Box(
                    Modifier
                        .requiredSize(W.dp, H.dp)
                        .graphicsLayer {
                            translationX = (x - W / 2).dp.toPx()
                            translationY = (y - H / 2).dp.toPx()
                            val s = scale * (1f - 0.15f * deck * (1f - newPage))
                            scaleX = s
                            scaleY = s
                            alpha = 1f - deck * (1f - newPage)
                            shape = RoundedCornerShape((40f * deck).coerceAtLeast(0f).dp)
                            clip = true
                            shadowElevation = (14f * deck).coerceAtLeast(0f).dp.toPx()
                        },
                ) { NebelwaldBackground() }
            }
        }
        ChromeMock(domains, swipe, deck, Modifier.graphicsLayer { alpha = 1f - chromeAway; translationY = chromeAway * 40.dp.toPx() })
    }
}

/**
 * The Android browser chrome as the app draws it: on a page, an opaque strip
 * with the address capsule over the dock (tab count, plus, menu); in the tab
 * switcher, the strip lets go and the dock becomes three round buttons on the
 * fog (archive, plus, Zen), with the gear on top.
 */
@Composable
private fun ChromeMock(domains: List<String>, swipe: Float, overview: Float, modifier: Modifier) {
    val zen = LocalZenColors.current
    val chrome = if (zen.isDark) ChromeDark else ChromeLight
    val lift = zen.lift.compositeOver(chrome)
    val button = lerp(lift, chrome, overview)
    Box(modifier.requiredSize(W.dp, H.dp)) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(132.dp)
                .graphicsLayer { alpha = 1f - overview }
                .background(chrome),
        ) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(zen.separator))
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)) {
            Box(Modifier.requiredWidth(W.dp).height(50.dp)) {
                domains.forEachIndexed { index, domain ->
                    Row(
                        Modifier
                            .align(Alignment.Center)
                            .requiredWidth((W - 24f).dp)
                            .height(50.dp)
                            .graphicsLayer {
                                translationX = ((index - swipe) * (W + 12f)).dp.toPx()
                                alpha = 1f - overview
                                translationY = (overview * 30f).dp.toPx()
                            }
                            .background(lift, CircleShape)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = zen.ink)
                        Text(domain, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = zen.ink, maxLines = 1, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = zen.ink)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.requiredWidth(W.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                DockCircle(button, overview) {
                    Box(Modifier.graphicsLayer { alpha = 1f - overview }) { TabCountGlyph(zen.ink) }
                    Icon(Icons.Outlined.Archive, contentDescription = null, tint = zen.ink, modifier = Modifier.graphicsLayer { alpha = overview })
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size((92f + 8f * overview).dp, (42f + 6f * overview).dp)
                        .shadow((2f * overview).coerceAtLeast(0f).dp, CircleShape)
                        .background(button, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Add, contentDescription = null, tint = zen.ink) }
                Spacer(Modifier.weight(1f))
                DockCircle(button, overview) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = zen.ink, modifier = Modifier.graphicsLayer { alpha = 1f - overview })
                    Icon(Icons.Rounded.Laptop, contentDescription = null, tint = zen.ink, modifier = Modifier.graphicsLayer { alpha = overview })
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 22.dp, end = 18.dp)
                .graphicsLayer { alpha = overview }
                .size(48.dp)
                .shadow(2.dp, CircleShape)
                .background(chrome, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Settings, contentDescription = null, tint = zen.ink) }
    }
}

@Composable
private fun DockCircle(fill: Color, overview: Float, content: @Composable () -> Unit) {
    Box(
        Modifier.size(48.dp).shadow((2f * overview).coerceAtLeast(0f).dp, CircleShape).background(fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun TabCountGlyph(ink: Color) {
    Box(Modifier.size(22.dp).border(2.dp, ink, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        Text("3", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ink)
    }
}

// endregion

// region Search

private val CoolSites = listOf(
    R.drawable.onboarding_fav_youtube, R.drawable.onboarding_fav_wikipedia, R.drawable.onboarding_fav_github,
    R.drawable.onboarding_fav_reddit, R.drawable.onboarding_fav_nytimes, R.drawable.onboarding_fav_discord,
)

/**
 * The Android search layer: an opaque sheet with big top corners, the
 * essentials in tonal tiles, the field with the private-tab eyes, and a
 * Gboard-like keyboard under it.
 */
@Composable
private fun SearchSheetMock(essentials: Int, modifier: Modifier) {
    val zen = LocalZenColors.current
    Column(
        modifier
            .requiredWidth(W.dp)
            .shadow(12.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
            .background(zen.sheet, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
            .padding(top = 18.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EssentialRow(CoolSites.take(3), visible = 3)
            AnimatedVisibility(essentials > 3, enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 300f)), exit = shrinkVertically(tween(300, 150))) {
                EssentialRow(CoolSites.drop(3), visible = essentials - 3)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().height(52.dp).background(zen.lift, CircleShape).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = zen.ink)
                Text(stringResource(R.string.browser_search_placeholder), fontSize = 18.sp, color = zen.ink.copy(alpha = 0.55f), modifier = Modifier.weight(1f))
                Icon(EyesIcons.Open, contentDescription = null, tint = zen.ink.copy(alpha = 0.7f))
            }
        }
        Spacer(Modifier.height(12.dp))
        GboardMock()
    }
}

@Composable
private fun EssentialRow(sites: List<Int>, visible: Int) {
    val zen = LocalZenColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sites.forEachIndexed { index, icon ->
            Box(Modifier.weight(1f).height(52.dp)) {
                androidx.compose.animation.AnimatedVisibility(
                    index < visible,
                    enter = scaleIn(spring(dampingRatio = 0.6f, stiffness = 300f), initialScale = 0.5f) + fadeIn(),
                    exit = scaleOut(tween(250), targetScale = 0.6f) + fadeOut(tween(200)),
                ) {
                    Box(Modifier.fillMaxSize().background(zen.lift, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        OnboardingAsset(icon, 26.dp, 6.dp)
                    }
                }
            }
        }
    }
}

/** A quiet Gboard: grey ground, flat white keys, the round action key in the accent. */
@Composable
private fun GboardMock() {
    val zen = LocalZenColors.current
    val dark = zen.isDark
    val ground = if (dark) Color(0xFF1F2124) else Color(0xFFE8EAED)
    val key = if (dark) Color(0xFF3C3F43) else Color.White
    val side = if (dark) Color(0xFF2D3034) else Color(0xFFD3D7DD)
    val label = if (dark) Color.White else Color(0xFF1F1F1F)
    Column(
        Modifier.fillMaxWidth().background(ground).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        @Composable
        fun keyBox(modifier: Modifier, fill: Color, content: @Composable () -> Unit) {
            Box(modifier.height(42.dp).background(fill, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) { content() }
        }
        @Composable
        fun letters(row: String, inset: Dp = 0.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEach { c -> keyBox(Modifier.weight(1f), key) { Text(c.lowercase(), fontSize = 20.sp, color = label) } }
            }
        }
        letters("QWERTYUIOP")
        letters("ASDFGHJKL", 18.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            keyBox(Modifier.weight(1.4f), side) { Icon(Icons.Rounded.KeyboardCapslock, contentDescription = null, tint = label) }
            "ZXCVBNM".forEach { c -> keyBox(Modifier.weight(1f), key) { Text(c.lowercase(), fontSize = 20.sp, color = label) } }
            keyBox(Modifier.weight(1.4f), side) { Icon(Icons.AutoMirrored.Rounded.KeyboardBackspace, contentDescription = null, tint = label) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            keyBox(Modifier.weight(1.5f), side) { Text("?123", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = label) }
            keyBox(Modifier.weight(1f), side) { Text(",", fontSize = 18.sp, color = label) }
            keyBox(Modifier.weight(4.5f), key) {}
            keyBox(Modifier.weight(1f), side) { Text(".", fontSize = 18.sp, color = label) }
            Box(Modifier.weight(1.5f).height(42.dp).background(zen.accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = zen.paper)
            }
        }
    }
}

// endregion

// region Drawers

/** The spaces drawer as in the app, under a browser moved aside: a Zen space on its gradient; the other spaces as dots. */
@Composable
private fun SpacesDrawerPage(showsNewTab: Boolean) {
    Box(Modifier.requiredSize(W.dp, H.dp).background(ZenPictureGradient)) {
        val column = (Travel - 40f) / 2f
        Box(
            Modifier
                .offset(x = (W - Travel + 20f).dp, y = 64.dp)
                .width(column.dp)
                .graphicsLayer { transformOrigin = TransformOrigin(0f, 0f); scaleX = 2f; scaleY = 2f },
        ) {
            SidebarSpace(showsNewTab = showsNewTab, ink = Color.Black, leaf = Color(0xFF161917))
        }
        Row(
            Modifier.align(Alignment.BottomEnd).requiredWidth(Travel.dp).padding(bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            listOf(1f, 0.25f, 0.25f).forEach { Box(Modifier.size(7.dp).background(Color.Black.copy(alpha = it), CircleShape)) }
        }
    }
}

private val FolderPoint = Offset(W - Travel + 110f, 136f)

/** The bookmarks behind the tab switcher: a folder opens like an accordion. */
@Composable
private fun BookmarksDrawerPage(folderOpen: Boolean) {
    val zen = LocalZenColors.current
    val open by animateFloatAsState(if (folderOpen) 1f else 0f, tween(400), label = "folder")
    Column(
        Modifier
            .requiredSize(W.dp, H.dp)
            .background(zen.background)
            .padding(start = (W - Travel).dp),
    ) {
        Text("Bookmarks", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = zen.ink, modifier = Modifier.padding(start = 24.dp, top = 70.dp, bottom = 14.dp))
        Column(
            Modifier
                .padding(horizontal = 12.dp)
                .background(zen.ink.copy(alpha = 0.06f * open), RoundedCornerShape(16.dp))
                .padding(bottom = (6f * open).dp),
        ) {
            FolderRow("Iceland trip", open)
            Column(
                Modifier
                    .padding(start = 28.dp)
                    .height((48f * 3f * open).dp)
                    .graphicsLayer { alpha = open; clip = true },
            ) {
                BookmarkRow(R.drawable.onboarding_fav_wikipedia, "Chasing the northern lights")
                BookmarkRow(R.drawable.onboarding_fav_googledocs, "Ring Road packing list")
                BookmarkRow(R.drawable.onboarding_fav_youtube, "Iceland in 4K")
            }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            FolderRow("Recipes", 0f)
            BookmarkRow(R.drawable.onboarding_fav_wikipedia, "Aurora – Wikipedia")
            BookmarkRow(R.drawable.onboarding_fav_github, "GitHub")
        }
    }
}

@Composable
private fun FolderRow(title: String, open: Float) {
    val zen = LocalZenColors.current
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (open > 0.5f) Icons.Rounded.Folder else Icons.Outlined.Folder, contentDescription = null, tint = zen.ink, modifier = Modifier.size(22.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = zen.ink, modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = zen.ink.copy(alpha = 0.4f), modifier = Modifier.rotate(90f * open))
    }
}

@Composable
private fun BookmarkRow(icon: Int, title: String) {
    val zen = LocalZenColors.current
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OnboardingAsset(icon, 22.dp, 5.dp)
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = zen.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The browser pushed aside for a drawer: darkened, rounded, with a shadow. */
private fun Modifier.pushedAside(drawer: Float): Modifier = graphicsLayer {
    translationX = (-Travel * drawer).dp.toPx()
    shape = RoundedCornerShape((ScreenCorner * min(1f, drawer * 8f)).coerceAtLeast(0f).dp)
    clip = true
    shadowElevation = (16f * drawer).coerceAtLeast(0f).dp.toPx()
}

@Composable
private fun Dim(amount: Float) {
    Box(Modifier.requiredSize(W.dp, H.dp).background(Color.Black.copy(alpha = amount.coerceIn(0f, 1f))))
}

// endregion

// region Link preview and the finger

/** Long-press a link: the page dims and the preview card grows out of it, with its round buttons under it. */
@Composable
private fun PeekOverlay(step: Int) {
    val open by animateFloatAsState(if (step >= 2) 1f else 0f, sp(0.42f, 0.84f), label = "peek")
    val scroll by animateFloatAsState(if (step == 4) 1f else 0f, tween(900), label = "scroll")
    val fingerX by animateFloatAsState(if (step >= 3) 220f else 130f, tween(250), label = "fx")
    val fingerY by animateFloatAsState(if (step == 4) 210f else if (step == 3) 390f else 410f, if (step == 4) tween(900) else tween(250), label = "fy")
    val fingerA by animateFloatAsState(if (step == 1 || step >= 3) 1f else 0f, tween(250), label = "fa")
    val zen = LocalZenColors.current
    Box(Modifier.requiredSize(W.dp, H.dp)) {
        Dim(0.28f * open)
        Column(
            Modifier
                .align(Alignment.Center)
                .offset(y = (-20).dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.3f, 0.66f)
                    val s = 0.1f + 0.9f * open
                    scaleX = s; scaleY = s; alpha = open.coerceIn(0f, 1f)
                },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(350.dp, 450.dp)
                    .shadow(20.dp, RoundedCornerShape(32.dp))
                    .clip(RoundedCornerShape(32.dp))
                    .background(Color.White),
            ) {
                Column(Modifier.offset(y = (-200f * scroll).dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AuroraPicture(Modifier.size(350.dp, 170.dp))
                    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Þingvellir National Park", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp, color = Color(0xFF1A1A1A))
                        Text("45 minutes from Reykjavík", fontSize = 15.sp, color = Color(0xFF666666))
                        TextLines(listOf(290.dp, 270.dp, 300.dp, 180.dp), 9.dp)
                        Text("Best time to go", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color(0xFF1A1A1A), modifier = Modifier.padding(top = 6.dp))
                        TextLines(listOf(300.dp, 260.dp, 290.dp, 300.dp, 220.dp, 280.dp, 240.dp), 9.dp)
                    }
                }
            }
            Row(Modifier.width(350.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                listOf(Icons.Rounded.MoreVert, Icons.Rounded.OpenInFull, Icons.Rounded.Close).forEach { icon ->
                    Box(Modifier.size(48.dp).background(if (zen.isDark) ChromeDark else ChromeLight, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = zen.ink)
                    }
                }
            }
        }
        Fingertip(fingerX, fingerY, fingerA, if (step == 1 || step >= 3) 1f else 1.4f)
    }
}

/** A finger on the screen. */
@Composable
private fun Fingertip(x: Float, y: Float, alpha: Float, scale: Float = 1f) {
    Box(
        Modifier
            .offset(x = (x - 39f).dp, y = (y - 39f).dp)
            .size(78.dp)
            .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale }
            .background(Color.Black.copy(alpha = 0.08f), CircleShape)
            .padding(12.dp)
            .background(Color.Black.copy(alpha = 0.22f), CircleShape),
    )
}

// endregion

// region Scenes

/** The Zen page: the tab switcher slides aside for the spaces drawer, a tab gets pinned into the space, and it all goes back. */
@Composable
internal fun ZenSyncPreview() {
    val drawer = remember { Animatable(0f) }
    var pinned by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            go(drawer, 1f, sp(0.6f, 0.9f))
            delay(1100)
            pinned = true
            delay(2600)
            go(drawer, 0f, sp(0.6f, 0.9f))
            delay(500)
            pinned = false
        }
    }
    MockScreen {
        SpacesDrawerPage(showsNewTab = pinned)
        Box(Modifier.requiredSize(W.dp, H.dp).pushedAside(drawer.value)) {
            BrowserScene(
                swipe = 2f, deck = 1f, focus = 2f,
                contentOrder = listOf(2, 1, 0),
                domains = listOf("github.com", "youtube.com", "aurora-guide.com"),
            )
            Dim((0.47f * drawer.value).coerceIn(0f, 1f))
        }
    }
}

/**
 * One screen for all the start choices, moving between them one step at a
 * time, the way the app does: a new tab with the search up, the tab
 * switcher, the last page, the spaces drawer beside the deck.
 */
@Composable
internal fun StartPreview(selection: LaunchDestination) {
    fun showsDeck(d: LaunchDestination) = d == LaunchDestination.TABS || d == LaunchDestination.SPACES
    val swipe = remember { Animatable(if (selection == LaunchDestination.SEARCH) 3f else 2f) }
    val newPage = remember { Animatable(if (selection == LaunchDestination.SEARCH) 1f else 0f) }
    val search = remember { Animatable(if (selection == LaunchDestination.SEARCH) 1f else 0f) }
    val deck = remember { Animatable(if (showsDeck(selection)) 1f else 0f) }
    val drawer = remember { Animatable(if (selection == LaunchDestination.SPACES) 1f else 0f) }

    LaunchedEffect(selection) {
        val wantsSearch = selection == LaunchDestination.SEARCH
        val wantsDeck = showsDeck(selection)
        val wantsDrawer = selection == LaunchDestination.SPACES
        if (search.targetValue > 0.5f && !wantsSearch) {
            go(search, 0f, Step); delay(180)
        }
        if (swipe.targetValue > 2.5f && !wantsSearch) {
            if (wantsDeck) {
                go(deck, 1f, Quick); go(newPage, 0f, Quick)
                delay(if (wantsDrawer) 250 else 350)
                swipe.snapTo(2f)
            } else {
                go(swipe, 2f, Slide); delay(400)
                newPage.snapTo(0f)
            }
        }
        // Picked again before the new tab had opened: it goes as it came.
        if (swipe.targetValue < 2.5f && newPage.targetValue > 0f && !wantsSearch) go(newPage, 0f, Quick)
        if (drawer.targetValue > 0.5f && !wantsDrawer) {
            go(drawer, 0f, Quick); delay(250)
        }
        if (wantsSearch) {
            if (swipe.targetValue < 2.5f) {
                if (deck.targetValue > 0.5f) {
                    go(newPage, 1f, Quick); delay(320)
                    swipe.snapTo(3f)
                    go(deck, 0f, Shrink)
                } else {
                    newPage.snapTo(1f)
                    go(swipe, 3f, Slide)
                }
                delay(450)
            }
            // A way back to the deck cut short: the new tab comes up again.
            if (deck.targetValue > 0f || newPage.targetValue < 1f) {
                go(deck, 0f, Shrink); go(newPage, 1f, Quick); delay(300)
            }
            if (search.targetValue < 0.5f) go(search, 1f, Step)
            return@LaunchedEffect
        }
        if ((deck.targetValue > 0.5f) != wantsDeck) {
            go(deck, if (wantsDeck) 1f else 0f, Shrink)
            if (wantsDrawer) delay(300)
        }
        if (wantsDrawer && drawer.targetValue < 0.5f) go(drawer, 1f, Shrink)
    }

    MockScreen {
        SpacesDrawerPage(showsNewTab = false)
        Box(Modifier.requiredSize(W.dp, H.dp).pushedAside(drawer.value)) {
            BrowserScene(
                swipe = swipe.value, deck = deck.value, focus = 2f + newPage.value,
                contentOrder = listOf(2, 1, 0),
                domains = listOf("github.com", "youtube.com", "aurora-guide.com", ""),
                newPageAfter = true,
                newPage = newPage.value,
            )
            Dim((0.06f * search.value).coerceIn(0f, 1f))
            SearchSheetMock(6, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - search.value) * H.dp.toPx() })
            Dim((0.47f * drawer.value).coerceIn(0f, 1f))
        }
    }
}

/**
 * "More to discover" as one app, used the whole time: picking a feature
 * leaves the last one the way it came, back to the article, and goes on from
 * there into the new one, whose run then repeats.
 */
@Composable
internal fun MoreScene(feature: OnboardingFeature) {
    val swipe = remember { Animatable(0f) }
    val focus = remember { Animatable(0f) }
    val deck = remember { Animatable(0f) }
    val drawer = remember { Animatable(0f) }
    val search = remember { Animatable(0f) }
    var folderOpen by remember { mutableStateOf(false) }
    var essentials by remember { mutableIntStateOf(3) }
    var peek by remember { mutableIntStateOf(0) }
    val fingerX = remember { Animatable(200f) }
    val fingerY = remember { Animatable(520f) }
    val fingerA = remember { Animatable(0f) }
    val press = remember { Animatable(1f) }

    LaunchedEffect(feature) {
        suspend fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float, spec: AnimationSpec<Float>, quick: Boolean = false, change: () -> Unit) {
            fingerX.snapTo(fromX); fingerY.snapTo(fromY)
            go(fingerA, 1f, tween(if (quick) 100 else 200))
            delay(if (quick) 120 else 250)
            change()
            go(fingerX, toX, spec); go(fingerY, toY, spec)
            delay(if (quick) 300 else 400)
            go(fingerA, 0f, tween(200))
        }
        suspend fun tap(x: Float, y: Float) {
            fingerX.snapTo(x); fingerY.snapTo(y)
            go(fingerA, 1f, tween(200)); delay(350)
            go(press, 0.8f, tween(120)); delay(140)
            go(press, 1f, tween(150)); delay(150)
            go(fingerA, 0f, tween(200))
        }

        // Back to the article, quickly, undoing what is open.
        go(fingerA, 0f, tween(120))
        if (peek > 0) { peek = 0; delay(250) }
        // Current values, not targets: a cleanup cut short has its target at
        // rest while the sheet still stands halfway.
        if (search.value > 0f || folderOpen) {
            go(search, 0f, sp(0.4f, 0.9f)); folderOpen = false
            essentials = 3
            delay(200)
        }
        if (drawer.value > 0f || deck.value > 0f || swipe.value != 0f || focus.value != 0f) {
            val q = sp(0.4f, 0.9f)
            go(drawer, 0f, q); go(deck, 0f, q); go(swipe, 0f, q); go(focus, 0f, q)
            delay(400)
        }
        focus.snapTo(0f)

        when (feature) {
            OnboardingFeature.PEEK -> {
                var lead = 300L
                while (true) {
                    delay(lead); lead = 800
                    peek = 1; delay(700)
                    peek = 2; delay(1000)
                    peek = 3; delay(300)
                    peek = 4; delay(1800)
                    peek = 0; delay(400)
                }
            }
            OnboardingFeature.ESSENTIALS -> {
                delay(250)
                go(search, 1f, Step)
                while (true) {
                    delay(1000)
                    for (n in 4..6) { essentials = n; delay(600) }
                    delay(2000)
                    for (n in 5 downTo 3) { essentials = n; delay(450) }
                }
            }
            OnboardingFeature.BOOKMARKS -> {
                delay(150)
                drag(200f, 520f, 120f, 400f, Shrink, quick = true) { go(deck, 1f, Shrink); go(focus, 2f, Shrink) }
                var first = true
                while (true) {
                    delay(if (first) 50 else 600)
                    drag(330f, 330f, 40f, 330f, Slide, quick = first) { go(drawer, 1f, Slide) }
                    first = false
                    delay(700)
                    tap(FolderPoint.x, FolderPoint.y); folderOpen = true
                    delay(2200)
                    tap(FolderPoint.x, FolderPoint.y); folderOpen = false
                    delay(900)
                    drag(30f, 330f, 330f, 330f, Slide) { go(drawer, 0f, Slide) }
                }
            }
            OnboardingFeature.GESTURES -> {
                while (true) {
                    delay(900)
                    drag(300f, 520f, 80f, 520f, Slide) { go(swipe, 1f, Slide); go(focus, 1f, Slide) }
                    delay(900)
                    drag(200f, 520f, 210f, 400f, Shrink) { go(deck, 1f, Shrink) }
                    delay(1200)
                    tap(200f, 290f); go(deck, 0f, Shrink)
                    delay(1000)
                    drag(100f, 520f, 320f, 520f, Slide) { go(swipe, 0f, Slide); go(focus, 0f, Slide) }
                }
            }
        }
    }

    val away by animateFloatAsState(if (peek >= 2) 1f else 0f, tween(250), label = "away")
    MockScreen {
        BookmarksDrawerPage(folderOpen)
        Box(Modifier.requiredSize(W.dp, H.dp).pushedAside(drawer.value)) {
            BrowserScene(
                swipe = swipe.value, deck = deck.value, focus = focus.value,
                domains = listOf("aurora-guide.com", "youtube.com", "github.com"),
                linkHighlighted = peek == 1,
                chromeAway = away,
            )
            PeekOverlay(peek)
            Dim((0.12f * search.value).coerceIn(0f, 1f))
            SearchSheetMock(essentials, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - search.value) * H.dp.toPx() })
            Dim((0.47f * drawer.value).coerceIn(0f, 1f))
        }
        Fingertip(fingerX.value, fingerY.value, fingerA.value, press.value)
    }
}

// endregion
