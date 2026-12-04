package de.kjell.zencompanion.ui.browser

import android.content.Context

/**
 * "Force dark mode" for the mini browser (iOS: `Browser/ForceDark/ForceDarkScript.swift`): the bundled Dark Reader 4.9.135,
 * wrapped so the app can switch it on and off per document (see
 * `assets/force-dark/force-dark.js`). The library and the wrapper are read
 * once per process, like the autoconsent bundle.
 *
 * The composed source defines `window.__zsDarkReader` and
 * `window.__zsForceDark`, then applies [active]. It runs in every frame, but
 * the wrapper itself only works in the top one.
 */
object ForceDarkScript {
    private const val ASSET_DIR = "force-dark"

    @Volatile
    private var library: String? = null

    @Volatile
    private var wrapper: String? = null

    /** The script that installs the library and switches it to [active]. */
    fun source(context: Context, active: Boolean): String {
        val darkReader = darkReader(context) ?: return ""
        val forceDark = wrapper(context) ?: return ""
        val on = active.toString()
        return buildString {
            appendLine("(function (exports, module, define) {")
            appendLine("if (window.__zsDarkReader) return;")
            appendLine("var previous = window.DarkReader;")
            append(darkReader)
            appendLine()
            appendLine("window.__zsDarkReader = window.DarkReader;")
            appendLine(
                "if (previous === undefined) { delete window.DarkReader; } else { window.DarkReader = previous; }",
            )
            appendLine("}).call(window);")
            append(forceDark)
            appendLine()
            append("window.__zsForceDark && window.__zsForceDark($on);")
        }
    }

    /**
     * Switches the library that is already in the document to [active]. Answers
     * false when the document never got the wrapper, so the caller can install
     * the whole script instead.
     */
    fun toggle(active: Boolean): String =
        "window.__zsForceDark ? (window.__zsForceDark(${active.toString()}), true) : false"

    private fun darkReader(context: Context): String? {
        library?.let { return it }
        return read(context, "darkreader.js")?.also { library = it }
    }

    private fun wrapper(context: Context): String? {
        wrapper?.let { return it }
        return read(context, "force-dark.js")?.also { wrapper = it }
    }

    private fun read(context: Context, name: String): String? = runCatching {
        context.assets.open("$ASSET_DIR/$name").bufferedReader().use { it.readText() }
    }.getOrNull()
}
