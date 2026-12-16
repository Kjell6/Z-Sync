package de.kjell.zencompanion.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.theme.LocalZenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** How far apart two whole screens stand while one is swiped away. */
private const val ScreenSpan = 520f
/** How far apart two apps stand inside a screen. */
private const val AppSpan = W + 24f
/** The apps' size while they change places. */
private const val DrawnBack = 0.84f
private val AppShape = RoundedCornerShape(ScreenCorner.dp)
/** Behind the apps while they are drawn back. */
private val Wallpaper = Brush.linearGradient(listOf(Color(0xFF5C7D6B), Color(0xFF294033)))

/**
 * What being the default browser means, in one picture: a link in Messages,
 * in the mail and in a note. Each is a screen of its own: a tap on the link
 * switches over to Tara inside it, the way the system switches between apps,
 * then the whole screen is swiped away for the next one.
 */
@Composable
internal fun DefaultBrowserDemo() {
    val reduceMotion = rememberReducedMotion()
    val isDark = LocalZenColors.current.isDark
    val samples = LinkSample.entries
    // The screen in front, and how far the next one has pushed it away.
    var current by remember { mutableIntStateOf(0) }
    val swipe = remember { Animatable(0f) }
    // Both apps are drawn back a little while Tara comes in front.
    val back = remember { Animatable(0f) }
    val open = remember { Animatable(0f) }
    val press = remember { Animatable(0f) }
    val finger = remember { Animatable(0f) }
    LaunchedEffect(reduceMotion) {
        /** Puts a screen in front, at rest, without any movement. */
        suspend fun show(index: Int, opened: Boolean) {
            current = index
            swipe.snapTo(0f)
            back.snapTo(0f)
            open.snapTo(if (opened) 1f else 0f)
            press.snapTo(0f)
            finger.snapTo(0f)
        }
        show(0, opened = reduceMotion)
        // Standing still, the page in Tara says the most.
        if (reduceMotion) return@LaunchedEffect
        while (true) {
            delay(1300)
            launch { finger.animateTo(1f, tween(200)) }
            launch { press.animateTo(1f, tween(280, easing = LinearOutSlowInEasing)) }
            delay(360)
            launch { finger.animateTo(0f, tween(140)) }
            // Back a little, over to Tara, and up to full size again.
            launch { back.animateTo(1f, sp(0.32f, 1f)) }
            delay(200)
            launch { open.animateTo(1f, sp(0.5f, 0.95f)) }
            delay(320)
            launch { back.animateTo(0f, sp(0.42f, 0.86f)) }
            delay(2200)
            launch { swipe.animateTo(1f, sp(0.6f, 0.95f)) }
            delay(900)
            show((current + 1) % samples.size, opened = false)
        }
    }

    Box(Modifier.clearAndSetSemantics {}) {
        FitScaled(W.dp, H.dp) {
            listOf(current, (current + 1) % samples.size).forEachIndexed { order, index ->
                key(index) {
                    val sample = samples[index]
                    val inFront = order == 0
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val position = order - swipe.value
                                translationX = (position * ScreenSpan).dp.toPx()
                                // Where the display is wider than the way out, it fades before it stops.
                                alpha = ((1f - abs(position)) * 4f).coerceIn(0f, 1f)
                                shape = AppShape
                                clip = true
                                shadowElevation = 16.dp.toPx()
                                ambientShadowColor = Color.Black.copy(alpha = 0.25f)
                                spotShadowColor = Color.Black.copy(alpha = 0.3f)
                            }
                            .background(Wallpaper),
                    ) {
                        AppCard({ if (inFront) -open.value else 0f }, { if (inFront) back.value else 0f }) {
                            LinkAppScreen(sample, isDark) { if (inFront) press.value else 0f }
                        }
                        AppCard({ if (inFront) 1f - open.value else 1f }, { if (inFront) back.value else 0f }) {
                            LinkPage(sample)
                            ChromeMock(domains = listOf(sample.domain), swipe = 0f, overview = 0f, modifier = Modifier, pageCount = 1)
                        }
                        if (inFront) {
                            Box(Modifier.graphicsLayer { alpha = finger.value }) {
                                Fingertip(sample.fingertip.x, sample.fingertip.y, 1f, color = if (isDark) Color.White else Color.Black)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** An app in the app switch: in front at [side] 0, beside it at -1 or 1, and smaller the further it is drawn [back]. */
@Composable
private fun AppCard(side: () -> Float, back: () -> Float, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val scale = lerp(1f, DrawnBack, back())
            scaleX = scale
            scaleY = scale
            translationX = (side() * AppSpan * scale).dp.toPx()
            shape = AppShape
            clip = true
            shadowElevation = (12f * back()).coerceAtLeast(0f).dp.toPx()
        },
    ) { content() }
}
