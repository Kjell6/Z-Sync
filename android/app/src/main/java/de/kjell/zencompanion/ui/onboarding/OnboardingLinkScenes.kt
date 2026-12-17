package de.kjell.zencompanion.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.NotificationAdd
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R

/**
 * The three links of [DefaultBrowserDemo]: the app each one is tapped in and
 * the website it leads to. [fingertip] lies on the link.
 */
internal enum class LinkSample(val domain: String, val fingertip: Offset) {
    MESSAGES("aurora-guide.com", Offset(176f, 268f)),
    MAIL("cafe-tati.com", Offset(126f, 347f)),
    NOTES("bike-repair.org", Offset(172f, 303f)),
}

// region The apps

private class AppColors(val background: Color, val ink: Color, val soft: Color, val fill: Color, val blue: Color, val onBlue: Color, val line: Color)

private val LightApp = AppColors(Color.White, Color(0xFF1F1F1F), Color(0xFF5F6368), Color(0xFFE9EEF6), Color(0xFF0B57D0), Color.White, Color(0x17000000))
private val DarkApp = AppColors(Color(0xFF131314), Color(0xFFE3E3E3), Color(0xFFA8ABB0), Color(0xFF2A2D32), Color(0xFFA8C7FA), Color(0xFF062E6F), Color(0x24FFFFFF))

/**
 * A messages, mail or notes app, hinted at the way they look on Android.
 * Drawn here, with no one's app icon or logo. [press] runs to 1 while the
 * finger is on the link.
 */
@Composable
internal fun LinkAppScreen(sample: LinkSample, isDark: Boolean, press: () -> Float) {
    val colors = if (isDark) DarkApp else LightApp
    Box(Modifier.fillMaxSize().background(colors.background)) {
        when (sample) {
            LinkSample.MESSAGES -> Messages(colors, press)
            LinkSample.MAIL -> Mail(colors, press)
            LinkSample.NOTES -> Notes(colors, isDark, press)
        }
    }
}

@Composable
private fun TopBar(ink: Color, vararg actions: ImageVector, middle: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 22.dp).height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = ink, modifier = Modifier.size(26.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { middle() }
        actions.forEach { Icon(it, contentDescription = null, tint = ink, modifier = Modifier.size(25.dp)) }
    }
}

@Composable
private fun Avatar(letter: String, size: Dp, color: Color) {
    Box(Modifier.size(size).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Text(letter, color = Color.White, fontSize = (size.value * 0.45f).sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AppLink(text: String, color: Color, press: () -> Float, modifier: Modifier) {
    Text(
        text,
        color = color,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        textDecoration = TextDecoration.Underline,
        modifier = modifier
            .drawBehind { drawRoundRect(color.copy(alpha = 0.2f * press()), cornerRadius = CornerRadius(8.dp.toPx())) }
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

@Composable
private fun BoxScope.Messages(colors: AppColors, press: () -> Float) {
    TopBar(colors.ink, Icons.Outlined.Videocam, Icons.Rounded.MoreVert) {
        Avatar("M", 40.dp, Color(0xFF7B5EA7))
        Text("Mia", color = colors.ink, fontSize = 22.sp)
    }
    Bubble("We have to go here!", colors.ink, colors.fill, RoundedCornerShape(24.dp, 24.dp, 24.dp, 6.dp), Modifier.offset(18.dp, 100.dp))
    // The link as a preview: the page's picture over its title.
    Column(
        Modifier
            .offset(18.dp, 154.dp)
            .width(272.dp)
            .clip(RoundedCornerShape(6.dp, 24.dp, 24.dp, 24.dp))
            .background(colors.fill)
            .drawWithContent {
                drawContent()
                drawRect(Color.Black.copy(alpha = 0.16f * press()))
            },
    ) {
        Photo(R.drawable.onboarding_aurora, Modifier.fillMaxWidth().height(140.dp))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Chasing the northern lights", color = colors.ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(LinkSample.MESSAGES.domain, color = colors.soft, fontSize = 14.sp, lineHeight = 18.sp)
        }
    }
    Bubble("Yes! When?", colors.onBlue, colors.blue, RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp), Modifier.align(Alignment.TopEnd).offset((-18).dp, 376.dp))
    Row(
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp).padding(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f).height(52.dp).background(colors.fill, CircleShape).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
            Text("Text message", color = colors.soft, fontSize = 17.sp)
        }
        Box(Modifier.size(52.dp).background(colors.fill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, tint = colors.blue, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun Bubble(text: String, ink: Color, fill: Color, shape: Shape, modifier: Modifier) {
    Box(modifier.height(48.dp).background(fill, shape).padding(horizontal = 17.dp), contentAlignment = Alignment.Center) {
        Text(text, color = ink, fontSize = 18.sp, maxLines = 1)
    }
}

@Composable
private fun BoxScope.Mail(colors: AppColors, press: () -> Float) {
    TopBar(colors.ink, Icons.Outlined.Archive, Icons.Outlined.Delete, Icons.Outlined.MailOutline)
    Row(Modifier.offset(24.dp, 88.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Your table is booked", color = colors.ink, fontSize = 25.sp, lineHeight = 32.sp)
        Text(
            "Inbox",
            color = colors.ink,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            modifier = Modifier.background(colors.fill, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
    Row(Modifier.offset(24.dp, 146.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        Avatar("C", 46.dp, Color(0xFFA5623A))
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Café Tati", color = colors.ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.alignByBaseline())
                Text("9:41", color = colors.soft, fontSize = 14.sp, lineHeight = 22.sp, modifier = Modifier.alignByBaseline())
            }
            Text("to me", color = colors.soft, fontSize = 15.sp, lineHeight = 20.sp)
        }
    }
    Text(
        "Hi Anna,\nsee you on Friday at 8 pm.\nHave a look at the menu before you come:",
        color = colors.ink,
        fontSize = 17.sp,
        lineHeight = 27.sp,
        modifier = Modifier.offset(24.dp, 222.dp),
    )
    AppLink("cafe-tati.com/menu", colors.blue, press, Modifier.offset(18.dp, 330.dp))
    Box(Modifier.offset(24.dp, 392.dp)) { TextLines(listOf(330.dp, 300.dp, 180.dp), 11.dp, colors.line) }
    Row(
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp).padding(bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MailButton("Reply", Icons.AutoMirrored.Outlined.Reply, colors, Modifier.weight(1f))
        MailButton("Forward", Icons.AutoMirrored.Outlined.Forward, colors, Modifier.weight(1f))
    }
}

@Composable
private fun MailButton(text: String, icon: ImageVector, colors: AppColors, modifier: Modifier) {
    Row(
        modifier.height(48.dp).border(1.5.dp, colors.soft.copy(alpha = 0.6f), CircleShape),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = colors.ink, modifier = Modifier.size(21.dp))
        Text(text, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

/** A note in its own colour, yellow as many keep them. */
@Composable
private fun BoxScope.Notes(colors: AppColors, isDark: Boolean, press: () -> Float) {
    Box(Modifier.fillMaxSize().background(if (isDark) Color(0xFF4A3D14) else Color(0xFFFFF1BD)))
    TopBar(colors.ink, Icons.Outlined.PushPin, Icons.Outlined.NotificationAdd)
    Text("Saturday", color = colors.ink, fontSize = 30.sp, lineHeight = 38.sp, modifier = Modifier.offset(26.dp, 86.dp))
    listOf("Buy coffee" to true, "Call Grandma" to true, "Fix the bike" to false).forEachIndexed { index, (text, done) ->
        Row(
            Modifier.offset(26.dp, (146 + index * 47).dp).height(34.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val ink = if (done) colors.ink.copy(alpha = 0.6f) else colors.ink
            Icon(if (done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, contentDescription = null, tint = ink, modifier = Modifier.size(25.dp))
            Text(text, color = ink, fontSize = 20.sp, textDecoration = if (done) TextDecoration.LineThrough else null)
        }
    }
    AppLink("bike-repair.org/chain", colors.blue, press, Modifier.offset(59.dp, 286.dp))
    Box(Modifier.offset(26.dp, 350.dp)) { TextLines(listOf(320.dp, 240.dp), 11.dp, colors.line) }
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 26.dp).padding(bottom = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        listOf(Icons.Outlined.AddBox, Icons.Outlined.Palette).forEach {
            Icon(it, contentDescription = null, tint = colors.ink, modifier = Modifier.size(25.dp))
        }
        Spacer(Modifier.weight(1f))
        Text("Edited 9:41", color = colors.soft, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = colors.ink, modifier = Modifier.size(25.dp))
    }
}

// endregion

// region The websites

/** The website behind [sample]'s link, in its own colours whatever the system's mode. */
@Composable
internal fun LinkPage(sample: LinkSample) = when (sample) {
    LinkSample.MESSAGES -> AuroraGuidePage()
    LinkSample.MAIL -> CafePage()
    LinkSample.NOTES -> BikeRepairPage()
}

@Composable
private fun Photo(@DrawableRes id: Int, modifier: Modifier, alignment: Alignment = Alignment.Center) {
    Image(painterResource(id), contentDescription = null, modifier = modifier, alignment = alignment, contentScale = ContentScale.Crop)
}

@Composable
private fun MenuGlyph() {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        repeat(2) { Box(Modifier.size(22.dp, 2.5.dp).background(Color.White, CircleShape)) }
    }
}

/** A travel magazine: the headline on a full-width photo. */
@Composable
private fun AuroraGuidePage() {
    Column(Modifier.fillMaxSize().background(Color.White), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(Modifier.fillMaxWidth().height(330.dp)) {
            Photo(R.drawable.onboarding_aurora, Modifier.fillMaxSize(), Alignment.BottomCenter)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.4f),
                        0.3f to Color.Transparent,
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.7f),
                    ),
                ),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp).padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Aurora Guide", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                MenuGlyph()
            }
            Text(
                "Chasing the\nnorthern lights",
                color = Color.White,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 37.sp,
                lineHeight = 43.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 26.dp).padding(bottom = 20.dp),
            )
        }
        Column(Modifier.padding(horizontal = 26.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(
                "Clear skies, no moon and a warm jacket: where to wait for them in Iceland.",
                color = Color(0xFF212121),
                fontFamily = FontFamily.Serif,
                fontSize = 19.sp,
                lineHeight = 28.sp,
            )
            TextLines(listOf(346.dp, 330.dp, 342.dp, 220.dp, 340.dp), 10.dp)
        }
    }
}

private val CafeInk = Color(0xFF43291A)
private val CafeAccent = Color(0xFFB5652E)
private val CafeMenu = listOf("Pastel de nata" to "1.80", "Galão" to "2.20", "Orange cake" to "3.50", "Toast" to "2.80")

/** A small café: its name, its picture and the menu. */
@Composable
private fun CafePage() {
    Column(Modifier.fillMaxSize().background(Color(0xFFFBF4E8)), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Café Tati",
            color = CafeInk,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Bold,
            fontSize = 36.sp,
            lineHeight = 44.sp,
            modifier = Modifier.padding(top = 22.dp),
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            listOf("Menu", "About", "Visit").forEachIndexed { index, text ->
                Text(
                    text,
                    color = CafeInk,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.drawBehind {
                        if (index == 0) {
                            val y = size.height + 4.dp.toPx()
                            drawLine(CafeAccent, Offset(0f, y), Offset(size.width, y), 2.5.dp.toPx(), StrokeCap.Round)
                        }
                    },
                )
            }
        }
        Photo(
            R.drawable.onboarding_cafe,
            Modifier.padding(horizontal = 18.dp).padding(top = 22.dp).fillMaxWidth().height(204.dp).clip(RoundedCornerShape(24.dp)),
        )
        Column(Modifier.padding(horizontal = 28.dp).padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CafeMenu.forEach { (dish, price) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(dish, color = CafeInk, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp)
                    Canvas(Modifier.weight(1f).height(26.dp)) {
                        val y = 19.dp.toPx()
                        drawLine(
                            CafeAccent.copy(alpha = 0.5f),
                            Offset(0f, y),
                            Offset(size.width, y),
                            2.dp.toPx(),
                            StrokeCap.Round,
                            PathEffect.dashPathEffect(floatArrayOf(0.1f, 5.dp.toPx())),
                        )
                    }
                    Text(price, color = CafeInk, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp)
                }
            }
        }
    }
}

/** A how-to site: bold and loud, with the steps as tabs. */
@Composable
private fun BikeRepairPage() {
    val ink = Color(0xFF151515)
    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(Modifier.fillMaxWidth().height(66.dp).background(ink).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("BIKE", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("REPAIR", color = Color(0xFFFF6152), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.weight(1f))
            MenuGlyph()
        }
        Photo(R.drawable.onboarding_bike, Modifier.fillMaxWidth().height(214.dp))
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Fix a chain\nin ten minutes", color = ink, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("1 Clean", "2 Open", "3 Swap").forEachIndexed { index, text ->
                    Box(
                        Modifier.height(38.dp).background(if (index == 0) Color(0xFFED4538) else Color(0xFFF0F0F0), CircleShape).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(text, color = if (index == 0) Color.White else ink, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                }
            }
            TextLines(listOf(346.dp, 330.dp, 342.dp, 220.dp), 10.dp)
        }
    }
}

// endregion
