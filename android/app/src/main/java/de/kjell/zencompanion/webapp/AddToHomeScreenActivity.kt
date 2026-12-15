package de.kjell.zencompanion.webapp

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import de.kjell.zencompanion.MainActivity
import de.kjell.zencompanion.R
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.ui.screens.pageHost
import de.kjell.zencompanion.ui.theme.ZenTheme
import java.security.MessageDigest

/** "Add to Home Screen" from the share sheet: the name to change, then the launcher's own question. */
class AddToHomeScreenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrEmpty()) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val facts = parsePageFacts(intent.getStringExtra(EXTRA_FACTS))
        setContent {
            ZenTheme {
                AddToHomeScreenDialog(
                    url = url,
                    title = title,
                    facts = facts,
                    onAdd = { app, name, icon ->
                        requestShortcut(app, name, icon)
                        finish()
                    },
                    onCancel = ::finish,
                )
            }
        }
    }

    private fun requestShortcut(app: WebApp, name: String, icon: Bitmap) {
        val launch = if (app.display == WebAppDisplay.BROWSER) {
            Intent(Intent.ACTION_VIEW, Uri.parse(app.startUrl), this, MainActivity::class.java)
        } else {
            WebAppActivity.intent(this, app, name)
        }
        val shortcut = ShortcutInfoCompat.Builder(this, shortcutId(app.startUrl))
            .setShortLabel(name)
            .setLongLabel(name)
            .setIntent(launch)
            .setIcon(IconCompat.createWithAdaptiveBitmap(icon))
            .build()
        // Throws when the launcher went away or the reader switched this very shortcut off.
        runCatching { ShortcutManagerCompat.requestPinShortcut(this, shortcut, null) }
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_FACTS = "facts"

        internal fun intent(context: Context, url: String, title: String, facts: String?): Intent =
            Intent(context, AddToHomeScreenActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_FACTS, facts)

        private fun shortcutId(startUrl: String): String = "web-" +
            MessageDigest.getInstance("SHA-256").digest(startUrl.toByteArray())
                .take(12).joinToString("") { "%02x".format(it) }
    }
}

@Composable
private fun AddToHomeScreenDialog(
    url: String,
    title: String,
    facts: PageFacts,
    onAdd: (WebApp, String, Bitmap) -> Unit,
    onCancel: () -> Unit,
) {
    var app by remember { mutableStateOf<WebApp?>(null) }
    var icon by remember { mutableStateOf<Bitmap?>(null) }
    // Null until the reader types: the site's own name may still arrive.
    var typedName by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val manifest = facts.manifestUrl?.let { FaviconLoader.text(it) }
        val found = webAppFor(url, title, facts, manifest)
        app = found
        icon = loadHomeScreenIcon(found)
    }
    val name = typedName ?: app?.name ?: facts.name ?: title
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.home_screen_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bitmap = icon
                        if (bitmap != null) {
                            Image(
                                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                                contentDescription = null,
                                // The launcher crops an adaptive icon the same way.
                                modifier = Modifier.size(56.dp).graphicsLayer {
                                    scaleX = 1.5f
                                    scaleY = 1.5f
                                },
                            )
                        } else {
                            CircularProgressIndicator(Modifier.size(28.dp))
                        }
                    }
                    Column {
                        Text(
                            pageHost(url).orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        app?.let {
                            Text(
                                stringResource(
                                    if (it.display == WebAppDisplay.BROWSER) {
                                        R.string.home_screen_opens_in_tab
                                    } else {
                                        R.string.home_screen_opens_as_app
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { typedName = it },
                    label = { Text(stringResource(R.string.home_screen_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = icon != null && name.isNotBlank(),
                onClick = {
                    val found = app
                    val bitmap = icon
                    if (found != null && bitmap != null) onAdd(found, name.trim(), bitmap)
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.home_screen_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
