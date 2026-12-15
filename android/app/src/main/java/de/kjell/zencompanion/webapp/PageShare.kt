package de.kjell.zencompanion.webapp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.service.chooser.ChooserAction
import android.webkit.WebView
import androidx.core.content.pm.ShortcutManagerCompat
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.screens.pageHost
import org.json.JSONTokener

/** A busy page answers late or never; the share sheet does not wait for it. */
private const val PAGE_FACTS_TIMEOUT_MS = 400L

/**
 * The share sheet for the page in [webView], with "Add to Home Screen" in it
 * where the launcher takes shortcuts.
 */
internal fun sharePage(context: Context, webView: WebView?, url: String, title: String) {
    if (url.isEmpty()) return
    if (webView == null || pageHost(url) == null || !ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
        shareUrl(context, url, title)
        return
    }
    var shared = false
    fun share(facts: String?) {
        if (shared) return
        shared = true
        shareUrl(context, url, title, AddToHomeScreenActivity.intent(context, url, title, facts))
    }
    webView.evaluateJavascript(PAGE_FACTS_SCRIPT) { raw ->
        share(runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull())
    }
    Handler(Looper.getMainLooper()).postDelayed({ share(null) }, PAGE_FACTS_TIMEOUT_MS)
}

/** The share sheet for an address; [addToHomeScreen] is what its extra action starts. */
internal fun shareUrl(context: Context, url: String, title: String, addToHomeScreen: Intent? = null) {
    if (url.isEmpty()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        if (title.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, title)
    }
    val chooser = Intent.createChooser(intent, null)
    if (addToHomeScreen != null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val action = ChooserAction.Builder(
                Icon.createWithResource(context, R.drawable.ic_add_to_home_screen),
                context.getString(R.string.home_screen_add),
                PendingIntent.getActivity(
                    context,
                    0,
                    addToHomeScreen,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            ).build()
            chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(action))
        } else {
            // No actions in the sheet before Android 14: it stands among the apps.
            chooser.putExtra(
                Intent.EXTRA_INITIAL_INTENTS,
                arrayOf<Parcelable>(
                    LabeledIntent(
                        addToHomeScreen,
                        context.packageName,
                        R.string.home_screen_add,
                        R.drawable.ic_add_to_home_screen,
                    ),
                ),
            )
        }
    }
    runCatching { context.startActivity(chooser) }
}
