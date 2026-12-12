package de.kjell.zencompanion.ui.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.Layers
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.ui.theme.LocalZenColors
import kotlinx.coroutines.delay

/** How wide the ads and archive demos stand on screen, so both pages look alike. */
private val DemoWidth = 316.dp

/** A placeholder line of text, as a capsule. */
@Composable
internal fun TextLines(widths: List<Dp>, height: Dp = 7.dp, color: Color = Color.Black.copy(alpha = 0.09f)) {
    Column(verticalArrangement = Arrangement.spacedBy(height)) {
        widths.forEach { Box(Modifier.width(it).height(height).background(color, CircleShape)) }
    }
}

// region Ads

/**
 * A page full of ads on a plain card: a sale banner, a sponsored product, a
 * video ad and a cookie banner stuck to the bottom. One after the other they
 * fold away. With blocking off they stay.
 */
@Composable
internal fun AdBlockDemo(blocking: Boolean, cookieBanners: Boolean) {
    val zen = LocalZenColors.current
    var blocked by remember { mutableIntStateOf(0) }
    LaunchedEffect(blocking, cookieBanners) {
        blocked = 0
        if (!blocking && !cookieBanners) return@LaunchedEffect
        while (true) {
            delay(1200)
            for (next in 1..4) { blocked = next; delay(550) }
            delay(2200)
            blocked = 0
        }
    }
    val shown = if (blocking) blocked else 0
    val bannerGone = cookieBanners && blocked >= 1
    val designHeight = 340.dp
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val scale = minOf(1f, maxHeight / designHeight)
        val width = minOf(maxWidth - 40.dp, DemoWidth) / scale
        val inner = width - 36.dp
        fun lines(vararg shares: Float) = shares.map { inner * it }
        val shape = RoundedCornerShape(28.dp)
        Box(
            Modifier
                .requiredSize(width, designHeight)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.2f))
                .clip(shape)
                .background(zen.cell),
        ) {
            Column(Modifier.padding(horizontal = 18.dp).padding(top = 18.dp)) {
                Folded(shown >= 2, 54.dp) { SaleBanner() }
                Text("Chasing the northern lights", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = zen.ink)
                Spacer(Modifier.height(10.dp))
                TextLines(lines(0.96f, 0.88f, 0.93f), color = zen.ink.copy(alpha = 0.09f))
                Spacer(Modifier.height(10.dp))
                Folded(shown >= 3, 62.dp) { ProductAd() }
                TextLines(lines(0.94f, 0.85f), color = zen.ink.copy(alpha = 0.09f))
                Spacer(Modifier.height(10.dp))
                Folded(shown >= 4, 64.dp) { VideoAd() }
                TextLines(lines(0.91f, 0.96f, 0.7f, 0.93f, 0.84f), color = zen.ink.copy(alpha = 0.09f))
                Spacer(Modifier.height(10.dp))
                Text("When to go", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = zen.ink)
                Spacer(Modifier.height(10.dp))
                TextLines(lines(0.94f, 0.88f, 0.96f, 0.78f, 0.92f, 0.85f, 0.67f), color = zen.ink.copy(alpha = 0.09f))
            }
            val drop by animateFloatAsState(if (bannerGone) 1f else 0f, spring(dampingRatio = 0.85f, stiffness = 220f), label = "banner")
            CookieBanner(
                Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { translationY = drop * 120.dp.toPx(); alpha = 1f - drop },
            )
        }
    }
}

/** An ad the blocker took out: it folds to nothing and the page closes up behind it. */
@Composable
private fun Folded(gone: Boolean, height: Dp, content: @Composable () -> Unit) {
    val springy = spring<Dp>(dampingRatio = 0.82f, stiffness = 220f)
    val h by animateDpAsState(if (gone) 0.dp else height, springy, label = "fold")
    val gap by animateDpAsState(if (gone) 0.dp else 10.dp, springy, label = "gap")
    val a by animateFloatAsState(if (gone) 0f else 1f, tween(250), label = "foldAlpha")
    Box(Modifier.fillMaxWidth().height(h.coerceAtLeast(0.dp)).graphicsLayer { alpha = a; scaleX = 0.94f + 0.06f * a; clip = true }) {
        Box(Modifier.fillMaxWidth().height(height)) { content() }
    }
    Spacer(Modifier.height(gap.coerceAtLeast(0.dp)))
}

@Composable
private fun AdTag(modifier: Modifier) {
    Text(
        "Ad",
        color = Color.White,
        fontSize = 8.sp,
        fontWeight = FontWeight.Black,
        modifier = modifier.padding(5.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
    )
}

@Composable
private fun SaleBanner() {
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFFFA733D), Color(0xFFE6336B)))),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("SPRING SALE", color = Color.White.copy(alpha = 0.85f), fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
                Text("20% off everything", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
            }
            Text(
                "Shop now",
                color = Color(0xFFD94533),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.background(Color.White, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        AdTag(Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun ProductAd() {
    Row(
        Modifier.fillMaxSize().background(Color.White, RoundedCornerShape(12.dp)).border(0.5.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(12.dp)).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(46.dp).background(Color(0xFFEBE6DB), RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Headphones, contentDescription = null, tint = Color(0xFF404040))
        }
        Column(Modifier.weight(1f)) {
            Text("Sponsored", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF808080))
            Text("Noise-cancelling headphones", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1F1F1F), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$129 · Free shipping", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Color(0xFF1A804D))
        }
        Text(
            "Buy",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.background(Color(0xFF2966D9), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun VideoAd() {
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF212B59), Color(0xFF61338C)))),
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.align(Alignment.Center))
        Text("Try Premium free for 30 days", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        AdTag(Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun CookieBanner(modifier: Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .shadow(10.dp)
            .background(Color.White)
            .padding(horizontal = 14.dp)
            .padding(top = 12.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val ink = Color(0xFF1F1F1F)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
            Text("We value your privacy", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ink)
        }
        Text("We and our 847 partners use cookies to personalise ads.", fontSize = 10.sp, color = ink.copy(alpha = 0.65f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).height(26.dp).border(1.dp, Color(0xFFBFBFBF), CircleShape), contentAlignment = Alignment.Center) {
                Text("Settings", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ink)
            }
            Box(Modifier.weight(1f).height(26.dp).background(Color(0xFF2966D9), CircleShape), contentAlignment = Alignment.Center) {
                Text("Accept all", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

// endregion

// region Archive

private class DemoTab(val id: String, val icon: Int, val title: String, val age: String, val hours: Double)

/** One tab for every step between two choices, so each choice moves a tab. */
private val DemoTabs = listOf(
    DemoTab("a", R.drawable.onboarding_fav_wikipedia, "Aurora", "Now", 0.0),
    DemoTab("b", R.drawable.onboarding_fav_googledocs, "Packing list", "13 hours", 13.0),
    DemoTab("f", R.drawable.onboarding_fav_github, "Side project", "2 days", 48.0),
    DemoTab("c", R.drawable.onboarding_fav_youtube, "Bike repair", "4 days", 96.0),
    DemoTab("d", R.drawable.onboarding_fav_nytimes, "Best films", "2 weeks", 336.0),
    DemoTab("e", R.drawable.onboarding_fav_reddit, "Headphones", "6 weeks", 1008.0),
)

/**
 * Open tabs and the Archive as two cards. Picking a time moves every older
 * tab down into the Archive, one row sliding from card to card.
 */
@Composable
internal fun ArchiveDemo(after: KeptPageLifetime) {
    val zen = LocalZenColors.current
    fun archived(tab: DemoTab) = after.millis?.let { tab.hours * 3_600_000 >= it } ?: false
    val open = DemoTabs.filterNot(::archived)
    val gone = DemoTabs.filter(::archived)
    val headerH = 44f
    val rowH = 38f
    val emptyH = 32f
    val padBottom = 14f
    fun paneHeight(n: Int) = headerH + (if (n == 0) emptyH else n * rowH) + padBottom
    val springy = spring<Dp>(dampingRatio = 0.85f, stiffness = 160f)
    val firstH by animateDpAsState(paneHeight(open.size).dp, springy, label = "pane1")
    val secondTop = firstH + 12.dp
    val secondH by animateDpAsState(paneHeight(gone.size).dp, springy, label = "pane2")
    val designHeight = (paneHeight(DemoTabs.size) + 12 + paneHeight(0)).dp
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val scale = minOf(0.88f, maxHeight / designHeight)
        val width = minOf(maxWidth - 40.dp, DemoWidth - 20.dp) / scale
        Box(Modifier.requiredSize(width, designHeight).graphicsLayer { scaleX = scale; scaleY = scale }) {
            Pane(R.string.onboarding_archive_open_tabs, Icons.Rounded.Layers, firstH, open.isEmpty(), Modifier)
            Pane(R.string.onboarding_archive_archive, Icons.Outlined.Archive, secondH, gone.isEmpty(), Modifier.offset(y = secondTop))
            DemoTabs.forEach { tab ->
                val inArchive = archived(tab)
                val slot = if (inArchive) gone.indexOf(tab) else open.indexOf(tab)
                val target = if (inArchive) secondTop + (headerH + slot * rowH).dp else (headerH + slot * rowH).dp
                val y by animateDpAsState(target, springy, label = "row${tab.id}")
                Row(
                    Modifier.offset(y = y).padding(horizontal = 18.dp).fillMaxWidth().height(rowH.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OnboardingAsset(tab.icon, 26.dp, 7.dp)
                    Text(tab.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = zen.ink, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(tab.age, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = zen.ink.copy(alpha = 0.45f))
                }
            }
        }
    }
}

@Composable
private fun Pane(title: Int, icon: ImageVector, height: Dp, empty: Boolean, modifier: Modifier) {
    val zen = LocalZenColors.current
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .shadow(3.dp, shape, ambientColor = Color.Black.copy(alpha = 0.15f))
            .clip(shape)
            .background(zen.cell)
            .padding(horizontal = 18.dp)
            .padding(top = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = zen.ink.copy(alpha = 0.45f), modifier = Modifier.size(18.dp))
            Text(stringResource(title), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = zen.ink.copy(alpha = 0.45f))
        }
        AnimatedVisibility(empty, enter = fadeIn(tween(300, 200)), exit = fadeOut(tween(100)), modifier = Modifier.offset(y = 34.dp)) {
            Text(stringResource(R.string.onboarding_archive_empty), fontSize = 17.sp, fontWeight = FontWeight.Medium, color = zen.ink.copy(alpha = 0.35f))
        }
    }
}

// endregion

// region Zen on the computer

/** The Zen space in the pictures: a cool periwinkle to lavender, so it stands out on the sage fog. */
internal val ZenPictureGradient = Brush.verticalGradient(listOf(Color(0xFFC9D3F2), Color(0xFFE3D6EF)))

private val Essentials = listOf(
    R.drawable.onboarding_fav_discord, R.drawable.onboarding_fav_nytimes, R.drawable.onboarding_fav_chatgpt,
    R.drawable.onboarding_fav_reddit, R.drawable.onboarding_fav_github, R.drawable.onboarding_fav_youtube,
)
private val Pinned = listOf(
    "ChatGPT" to R.drawable.onboarding_fav_chatgpt,
    "YouTube" to R.drawable.onboarding_fav_youtube,
    "Google Docs" to R.drawable.onboarding_fav_googledocs,
)

/** One Zen space as the sidebar shows it: essentials, the space name, pinned tabs. */
@Composable
internal fun SidebarSpace(showsNewTab: Boolean, ink: Color, listIndent: Dp = 0.dp, leaf: Color = ink) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Essentials.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    row.forEach { icon ->
                        Box(
                            Modifier.weight(1f).height(30.dp).background(ink.copy(alpha = 0.06f), RoundedCornerShape(9.dp)),
                            contentAlignment = Alignment.Center,
                        ) { OnboardingAsset(icon, 14.dp) }
                    }
                }
            }
        }
        Row(Modifier.padding(start = listIndent, top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.foundation.Image(
                painterResource(R.drawable.zen_leaf),
                contentDescription = null,
                colorFilter = ColorFilter.tint(leaf),
                modifier = Modifier.size(13.dp),
            )
            Text("Personal", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ink)
        }
        Pinned.forEach { (title, icon) ->
            Row(Modifier.padding(start = listIndent), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OnboardingAsset(icon, 13.dp)
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = ink)
            }
        }
        Box(Modifier.padding(start = listIndent).fillMaxWidth().height(1.dp).background(ink.copy(alpha = 0.15f)))
        AnimatedVisibility(
            showsNewTab,
            enter = scaleIn(spring(dampingRatio = 0.7f, stiffness = 200f), initialScale = 0.6f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)) + fadeIn(),
            exit = fadeOut(tween(300)),
            modifier = Modifier.padding(start = listIndent),
        ) {
            Row(
                Modifier.offset(x = (-6).dp).background(Color.White.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                OnboardingAsset(R.drawable.onboarding_cafe, 13.dp, 3.dp)
                Text("Quiet cafés in Lisbon", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
            }
        }
    }
}

/**
 * Zen's sidebar on a laptop. A tab opened on the computer shows up in the
 * sidebar a moment later.
 */
@Composable
internal fun ZenDevicesIllustration() {
    var newTab by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1400); newTab = true
            delay(2800); newTab = false
        }
    }
    FitScaled(380.dp, 260.dp) {
        Column(Modifier.fillMaxSize().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // The lid: a dark bezel round the window.
            Box(
                Modifier
                    .shadow(18.dp, RoundedCornerShape(13.dp), ambientColor = Color.Black.copy(alpha = 0.3f))
                    .background(Color(0xFF121212), RoundedCornerShape(13.dp))
                    .border(1.2.dp, Color(0xFF999999), RoundedCornerShape(13.dp))
                    .padding(7.dp),
            ) {
                Box(Modifier.size(320.dp, 200.dp).clip(RoundedCornerShape(5.dp))) {
                    Box(Modifier.requiredSize(640.dp, 400.dp).graphicsLayer { scaleX = 0.5f; scaleY = 0.5f }) {
                        ZenWindow(newTab)
                    }
                }
            }
            // The base.
            Box(
                Modifier
                    .size(378.dp, 12.dp)
                    .background(
                        Brush.verticalGradient(listOf(Color(0xFFDBDBDB), Color(0xFFA8A8A8))),
                        RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp, bottomStart = 10.dp, bottomEnd = 10.dp),
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.size(62.dp, 4.dp).background(Color(0xFF949494), RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp)))
            }
        }
    }
}

@Composable
private fun ZenWindow(newTab: Boolean) {
    val line = Color.Black.copy(alpha = 0.45f)
    val ink = Color.Black
    Row(Modifier.fillMaxSize().background(ZenPictureGradient)) {
        Column(Modifier.width(210.dp).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.ViewSidebar, contentDescription = null, tint = line, modifier = Modifier.size(15.dp))
                Spacer(Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = line, modifier = Modifier.size(15.dp))
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = line, modifier = Modifier.size(15.dp))
            }
            Box(
                Modifier.fillMaxWidth().height(30.dp).background(Color.Black.copy(alpha = 0.05f), RoundedCornerShape(9.dp)).padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("aurora-guide.com", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.Black.copy(alpha = 0.6f))
            }
            SidebarSpace(showsNewTab = newTab, ink = ink, listIndent = 8.dp, leaf = Color(0xFF161917))
        }
        Box(
            Modifier
                .padding(top = 10.dp, bottom = 10.dp, end = 10.dp)
                .fillMaxSize()
                .shadow(4.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White),
        ) {
            AuroraArticle()
        }
    }
}

// endregion
