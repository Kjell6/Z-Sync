package de.kjell.zencompanion.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.theme.LocalZenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The link's preview in the chat, in the scene's own size.
private const val CardX = 18f
private const val CardY = 180f
private const val CardWidth = 270f
private const val CardHeight = 196f
private const val CardCorner = 24f
private const val CardScale = CardWidth / W
/** The card's height on the page it is cut out of. */
private const val CardCrop = CardHeight / CardScale

/**
 * What being the default browser means, in one picture: a friend sends a
 * link, a tap on its preview, and the preview grows into the page, open in
 * Tara.
 */
@Composable
internal fun DefaultBrowserDemo() {
    val reduceMotion = rememberReducedMotion()
    val isDark = LocalZenColors.current.isDark
    val colors = chatColors(isDark)
    val open = remember { Animatable(0f) }
    // The browser's bars follow the page a moment later.
    val bars = remember { Animatable(0f) }
    val caption = remember { Animatable(1f) }
    val press = remember { Animatable(0f) }
    val finger = remember { Animatable(0f) }
    LaunchedEffect(reduceMotion) {
        val end = if (reduceMotion) 1f else 0f
        open.snapTo(end)
        bars.snapTo(end)
        caption.snapTo(1f - end)
        press.snapTo(0f)
        finger.snapTo(0f)
        if (reduceMotion) return@LaunchedEffect
        while (true) {
            delay(1100)
            launch { finger.animateTo(1f, tween(200)) }
            launch { press.animateTo(1f, tween(280, easing = LinearOutSlowInEasing)) }
            delay(340)
            launch { finger.animateTo(0f, tween(180)) }
            launch { caption.animateTo(0f, tween(180)) }
            launch { press.animateTo(0f, tween(200)) }
            launch { open.animateTo(1f, sp(0.55f, 0.88f)) }
            delay(300)
            launch { bars.animateTo(1f, sp(0.5f, 0.85f)) }
            delay(3000)
            launch { bars.animateTo(0f, tween(220, easing = FastOutLinearInEasing)) }
            launch { open.animateTo(0f, sp(0.5f, 0.95f)) }
            launch { caption.animateTo(1f, tween(200, delayMillis = 220)) }
            delay(800)
        }
    }

    MockScreen {
        Chat(colors)
        // The article, cut to the card's frame and at the card's scale.
        Box(
            Modifier
                .requiredSize(W.dp, H.dp)
                .graphicsLayer {
                    val t = open.value
                    val shrink = 1f - 0.04f * press.value
                    val scale = lerp(CardScale, 1f, t) * shrink
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    // Pressed, it shrinks about its middle.
                    translationX = (CardX * (1f - t) + CardWidth / 2 * (1f - shrink)).dp.toPx()
                    translationY = (CardY * (1f - t) + CardHeight / 2 * (1f - shrink)).dp.toPx()
                    shape = TopCrop(
                        height = lerp(CardCrop, H, t).dp.toPx(),
                        corner = (CardCorner / CardScale * (1f - t)).coerceAtLeast(0f).dp.toPx(),
                    )
                    clip = true
                    shadowElevation = (2f + 14f * t).coerceAtLeast(0f).dp.toPx()
                },
        ) {
            AuroraArticle()
            Column(
                Modifier
                    .offset(y = ArticlePictureHeight.dp)
                    .fillMaxWidth()
                    .height((CardCrop - ArticlePictureHeight).dp)
                    .graphicsLayer { alpha = caption.value }
                    .background(colors.incoming)
                    .padding(horizontal = (14f / CardScale).dp),
                verticalArrangement = Arrangement.spacedBy((3f / CardScale).dp, Alignment.CenterVertically),
            ) {
                Text("Chasing the northern lights", color = colors.ink, fontSize = (16f / CardScale).sp, lineHeight = (20f / CardScale).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("aurora-guide.com", color = colors.ink.copy(alpha = 0.6f), fontSize = (14f / CardScale).sp, lineHeight = (18f / CardScale).sp, maxLines = 1)
            }
        }
        ChromeMock(
            domains = listOf("aurora-guide.com"),
            swipe = 0f,
            overview = 0f,
            modifier = Modifier.graphicsLayer {
                translationY = ((1f - bars.value) * 140f).dp.toPx()
                alpha = if (bars.value > 0.01f) 1f else 0f
            },
            pageCount = 1,
        )
        Box(Modifier.graphicsLayer { alpha = finger.value }) {
            Fingertip(196f, 316f, 1f, color = if (isDark) Color.White else Color.Black)
        }
    }
}

/** The top [height] of what it clips, with round corners. */
private data class TopCrop(val height: Float, val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(0f, 0f, size.width, height.coerceAtMost(size.height), CornerRadius(corner)))
}

private class ChatColors(val background: Color, val header: Color, val incoming: Color, val outgoing: Color, val ink: Color)

private fun chatColors(dark: Boolean) = if (dark) {
    ChatColors(Color(0xFF0F1414), Color(0xFF1C2421), Color(0xFF2B3330), Color(0xFF3D6B61), Color(0xFFF0F0F0))
} else {
    ChatColors(Color.White, Color(0xFFF2F5F3), Color(0xFFE7EBE9), Color(0xFF264540), Color(0xFF1A1A1A))
}

@Composable
private fun Chat(colors: ChatColors) {
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(
            Modifier.fillMaxWidth().height(104.dp).background(colors.header).padding(top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.size(46.dp).background(Color(0xFF8CAD9E), CircleShape), contentAlignment = Alignment.Center) {
                Text("M", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Mia", color = colors.ink, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Bubble("We have to go here!", colors.ink, colors.incoming, Modifier.offset(x = CardX.dp, y = 124.dp))
        Bubble(
            "Booking flights now",
            Color.White,
            colors.outgoing,
            Modifier.align(Alignment.TopEnd).offset(x = -CardX.dp, y = 392.dp),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp)
                .fillMaxWidth()
                .height(46.dp)
                .background(colors.header, CircleShape)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) { Text("Message", color = colors.ink.copy(alpha = 0.45f), fontSize = 17.sp) }
    }
}

@Composable
private fun Bubble(text: String, ink: Color, fill: Color, modifier: Modifier) {
    Box(
        modifier.height(44.dp).background(fill, CircleShape).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = ink, fontSize = 17.sp, maxLines = 1) }
}
