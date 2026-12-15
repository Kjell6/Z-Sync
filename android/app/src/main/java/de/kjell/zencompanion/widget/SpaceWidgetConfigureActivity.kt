package de.kjell.zencompanion.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.GlanceAppWidgetManager
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenTheme
import kotlinx.coroutines.launch
import java.io.File

/**
 * Picks what a Space or Spaces widget shows, when it is placed and again from
 * the widget's settings (iOS: the widget's "Edit Widget" picker). A Space
 * widget takes one space; a Spaces widget up to six, in the order picked.
 */
class SpaceWidgetConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Backing out leaves no widget behind that was never set up.
        setResult(RESULT_CANCELED, result(widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val isSpaces = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className ==
            SpacesWidgetReceiver::class.java.name
        enableEdgeToEdge()
        val spaces = WidgetData.load(this).spaces
        setContent {
            ZenTheme {
                val scope = rememberCoroutineScope()
                val finishWith: () -> Unit = {
                    scope.launch {
                        val glanceId = GlanceAppWidgetManager(this@SpaceWidgetConfigureActivity).getGlanceIdBy(widgetId)
                        val widget = if (isSpaces) SpacesWidget() else SpaceWidget()
                        widget.refresh(this@SpaceWidgetConfigureActivity, glanceId)
                        setResult(RESULT_OK, result(widgetId))
                        finish()
                    }
                }
                if (isSpaces) {
                    val picked = remember {
                        mutableStateListOf<String>().apply {
                            addAll(SpaceWidgetChoice.getAll(this@SpaceWidgetConfigureActivity, widgetId).filter { id -> spaces.any { it.id == id } })
                        }
                    }
                    SpacePicker(
                        title = stringResource(R.string.widget_pick_spaces),
                        hint = stringResource(R.string.widget_pick_spaces_hint),
                        spaces = spaces,
                        isPicked = { it.id in picked },
                        order = { picked.indexOf(it.id).takeIf { i -> i >= 0 }?.plus(1) },
                        onTap = { space ->
                            if (space.id in picked) picked.remove(space.id)
                            else if (picked.size < MaxSpaces) picked.add(space.id)
                        },
                        onDone = {
                            SpaceWidgetChoice.setAll(this@SpaceWidgetConfigureActivity, widgetId, picked.toList())
                            finishWith()
                        },
                    )
                } else {
                    val picked = remember { SpaceWidgetChoice.get(this@SpaceWidgetConfigureActivity, widgetId) }
                    SpacePicker(
                        title = stringResource(R.string.widget_pick_space),
                        hint = null,
                        spaces = spaces,
                        isPicked = { it.id == picked },
                        order = { null },
                        onTap = { space ->
                            SpaceWidgetChoice.set(this@SpaceWidgetConfigureActivity, widgetId, space.id)
                            finishWith()
                        },
                        onDone = null,
                    )
                }
            }
        }
    }

    private fun result(widgetId: Int) = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

    private companion object {
        /** What the wide Spaces widget holds. */
        const val MaxSpaces = 6
    }
}

@Composable
private fun SpacePicker(
    title: String,
    hint: String?,
    spaces: List<WidgetData.Space>,
    isPicked: (WidgetData.Space) -> Boolean,
    order: (WidgetData.Space) -> Int?,
    onTap: (WidgetData.Space) -> Unit,
    onDone: (() -> Unit)?,
) {
    val colors = LocalZenColors.current
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.grouped)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
    ) {
        Text(
            text = title,
            color = colors.ink,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 24.dp, bottom = if (hint != null) 6.dp else 16.dp),
        )
        if (spaces.isEmpty()) {
            Text(
                text = stringResource(R.string.widget_pick_space_empty),
                color = colors.ink.copy(alpha = 0.6f),
                fontSize = 16.sp,
            )
            return@Column
        }
        if (hint != null) {
            Text(
                text = hint,
                color = colors.ink.copy(alpha = 0.7f),
                fontSize = 15.sp,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(spaces, key = { it.id }) { space ->
                SpaceRow(space, isPicked(space), order(space)) { onTap(space) }
            }
        }
        if (onDone != null) {
            Box(
                Modifier
                    .padding(vertical = 16.dp)
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(colors.accent)
                    .clickable(onClick = onDone),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.widget_done),
                    color = colors.paper,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SpaceRow(space: WidgetData.Space, isPicked: Boolean, order: Int?, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = LocalZenColors.current
    val ink = when (space.isDark) {
        true -> Color.White
        false -> Color.Black
        null -> colors.ink
    }
    val backdrop = remember(space.backdropFile) { bitmap(context, space.backdropFile) }
    val icon = remember(space.iconFile) { bitmap(context, space.iconFile) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.space)
            .clickable(onClick = onClick),
    ) {
        if (backdrop != null) {
            Image(backdrop.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        } else if (space.backdropFile == null) {
            Image(
                androidx.compose.ui.res.painterResource(R.drawable.widget_space_fog),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Image(
                    icon.asImageBitmap(),
                    contentDescription = null,
                    colorFilter = if (space.tintsIcon) ColorFilter.tint(ink) else null,
                    modifier = Modifier.size(22.dp),
                )
                Box(Modifier.width(12.dp))
            }
            Text(
                text = space.name,
                color = ink,
                fontSize = 17.sp,
                fontWeight = if (isPicked) FontWeight.Bold else FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (order != null) {
                // The position this space takes in the widget.
                Box(
                    Modifier.size(26.dp).clip(RoundedCornerShape(13.dp)).background(ink),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = order.toString(),
                        color = if (ink == Color.White) Color.Black else Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else if (isPicked) {
                Image(
                    androidx.compose.ui.res.painterResource(R.drawable.ic_checkmark),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(ink),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun bitmap(context: android.content.Context, file: String?) =
    file?.let { runCatching { BitmapFactory.decodeFile(File(WidgetData.iconsDirectory(context), it).path) }.getOrNull() }
