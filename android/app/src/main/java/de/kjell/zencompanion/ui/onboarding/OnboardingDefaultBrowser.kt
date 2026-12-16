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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.theme.LocalZenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** How far apart two whole screens stand while one is swiped away. */
private const val ScreenSpan = 520f
private val AppShape = RoundedCornerShape(ScreenCorner.dp)
/** Behind the app while it steps back. */
private val Behind = Color(0xFF294033)

/**
 * What being the default browser means, in one picture: a link in Messages,
 * in the mail and in a note. Each is a screen of its own: a tap on the link,
 * and Tara comes up over the app until it fills the screen. Then the whole
 * screen is swiped away for the next one.
 */
@Composable
internal fun DefaultBrowserDemo() {
    val reduceMotion = rememberReducedMotion()
    val isDark = LocalZenColors.current.isDark
    val samples = LinkSample.entries
    // The screen in front, and how far the next one has pushed it away.
    var current by remember { mutableIntStateOf(0) }
    val swipe = remember { Animatable(0f) }
    // Tara has come up over the app the link was in.
    val open = remember { Animatable(0f) }
    val press = remember { Animatable(0f) }
    val finger = remember { Animatable(0f) }
    LaunchedEffect(reduceMotion) {
        /** Puts a screen in front, at rest, without any movement. */
        suspend fun show(index: Int, opened: Boolean) {
            current = index
            swipe.snapTo(0f)
            open.snapTo(if (opened) 1f else 0f)
            press.snapTo(0f)
            finger.snapTo(0f)
        }
        show(0, opened = reduceMotion)
        // Standing still, the page in Tara says the most.
        if (reduceMotion) return@LaunchedEffect
        while (true) {
            delay(1200)
            launch { finger.animateTo(1f, tween(500, easing = LinearOutSlowInEasing)) }
            // Rests on the link for a moment, then taps.
            delay(850)
            launch { press.animateTo(1f, tween(180, easing = LinearOutSlowInEasing)) }
            delay(320)
            launch { press.animateTo(0f, tween(200)) }
            delay(150)
            launch { open.animateTo(1f, sp(0.75f, 0.92f)) }
            launch { finger.animateTo(0f, tween(200)) }
            delay(3000)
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
                            .background(Behind),
                    ) {
                        val opened = { if (inFront) open.value else 0f }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val scale = 1f - 0.08f * opened()
                                    scaleX = scale
                                    scaleY = scale
                                    shape = AppShape
                                    clip = true
                                }
                                .drawWithContent {
                                    drawContent()
                                    drawRect(Color.Black, alpha = (0.3f * opened()).coerceIn(0f, 1f))
                                },
                        ) {
                            LinkAppScreen(sample, isDark) { if (inFront) press.value else 0f }
                        }
                        Box(
                            Modifier.fillMaxSize().graphicsLayer {
                                translationY = ((H + 40f) * (1f - opened())).dp.toPx()
                                shape = AppShape
                                clip = true
                                shadowElevation = 16.dp.toPx()
                            },
                        ) {
                            LinkPage(sample)
                            ChromeMock(domains = listOf(sample.domain), swipe = 0f, overview = 0f, modifier = Modifier, pageCount = 1)
                        }
                        if (inFront) {
                            Box(
                                Modifier.graphicsLayer {
                                    alpha = finger.value
                                    // Comes in from below, so it reads as a finger before it taps.
                                    translationX = (36f * (1f - finger.value)).dp.toPx()
                                    translationY = (90f * (1f - finger.value)).dp.toPx()
                                },
                            ) {
                                Fingertip(
                                    sample.fingertip.x,
                                    sample.fingertip.y,
                                    1f,
                                    scale = 1.15f - 0.35f * press.value,
                                    color = if (isDark) Color.White else Color.Black,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
