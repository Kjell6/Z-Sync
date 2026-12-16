package de.kjell.zencompanion.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.theme.LocalZenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SceneWidth = 330.dp
private val SceneHeight = 400.dp
private val IconSize = 84.dp
private val PageWidth = 208.dp
private val PageHeight = 216.dp

/** The icon's middle (56, 262), seen from the page. */
private val PageOrigin = TransformOrigin((56f - 122f) / 208f, (262f - 184f) / 216f)

/** From the link in the message to the middle of the icon. */
private val FlightX = (-40).dp
private val FlightY = 176.5.dp

/**
 * What being the default browser means, in one picture: a link leaves a
 * message, flies into the app's icon, and the page grows out of it.
 */
@Composable
internal fun DefaultBrowserDemo() {
    val zen = LocalZenColors.current
    val reduceMotion = rememberReducedMotion()
    val linkShown = remember { Animatable(0f) }
    val flight = remember { Animatable(0f) }
    val bump = remember { Animatable(0f) }
    val page = remember { Animatable(0f) }
    LaunchedEffect(reduceMotion) {
        linkShown.snapTo(0f)
        flight.snapTo(0f)
        bump.snapTo(0f)
        page.snapTo(if (reduceMotion) 1f else 0f)
        if (reduceMotion) return@LaunchedEffect
        while (true) {
            delay(900)
            linkShown.animateTo(1f, tween(250))
            delay(250)
            launch {
                delay(400)
                linkShown.animateTo(0f, tween(150))
            }
            flight.animateTo(1f, tween(420))
            launch {
                bump.animateTo(1f, tween(130))
                bump.animateTo(0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
            }
            delay(120)
            page.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 160f))
            delay(2400)
            page.animateTo(0f, tween(350))
            flight.snapTo(0f)
        }
    }

    FitScaled(SceneWidth, SceneHeight) {
        Box(Modifier.requiredSize(SceneWidth, SceneHeight)) {
            MessageCard()
            // Both under the icon: the page is scaled about its middle and comes
            // out of it, the link goes into it.
            val pageShape = RoundedCornerShape(26.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(PageWidth, PageHeight)
                    .graphicsLayer {
                        transformOrigin = PageOrigin
                        val scale = 0.2f + 0.8f * page.value
                        scaleX = scale
                        scaleY = scale
                        alpha = page.value.coerceIn(0f, 1f)
                    }
                    .shadow(10.dp, pageShape, ambientColor = Color.Black.copy(alpha = 0.25f))
                    .clip(pageShape)
                    .background(Color.White),
            ) {
                ArticleTop(PageWidth)
            }
            Text(
                "aurora-guide.com",
                color = Color.White,
                fontSize = 16.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .offset(x = 16.dp, y = 69.dp)
                    .graphicsLayer {
                        translationX = FlightX.toPx() * flight.value
                        translationY = FlightY.toPx() * flight.value
                        val scale = 1f - 0.7f * flight.value
                        scaleX = scale
                        scaleY = scale
                        alpha = linkShown.value
                    }
                    .background(colorResource(R.color.ic_launcher_background), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
            Box(
                Modifier
                    .offset(x = 14.dp, y = 220.dp)
                    .graphicsLayer { scaleX = 1f + 0.14f * bump.value; scaleY = scaleX }
                    .shadow(8.dp, RoundedCornerShape(IconSize * 0.26f)),
            ) {
                OnboardingAsset(R.drawable.ic_app_mark, IconSize, IconSize * 0.26f)
            }
        }
    }
}

@Composable
private fun MessageCard() {
    val zen = LocalZenColors.current
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier
            .width(286.dp)
            .shadow(3.dp, shape, ambientColor = Color.Black.copy(alpha = 0.15f))
            .clip(shape)
            .background(zen.cell)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.onboarding_default_messages),
            fontSize = 14.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            color = zen.ink.copy(alpha = 0.45f),
        )
        Column(
            Modifier
                .background(zen.ink.copy(alpha = 0.08f), RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BubbleText("We have to go here!", zen.ink)
            BubbleText("aurora-guide.com", zen.ink, underlined = true)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier
                    .background(zen.ink, RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                BubbleText("Booking flights now", zen.paper)
            }
        }
    }
}

@Composable
private fun BubbleText(text: String, color: Color, underlined: Boolean = false) {
    Text(
        text,
        color = color,
        fontSize = 16.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        textDecoration = if (underlined) TextDecoration.Underline else null,
    )
}
