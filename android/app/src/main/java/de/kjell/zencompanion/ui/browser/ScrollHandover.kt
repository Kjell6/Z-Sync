package de.kjell.zencompanion.ui.browser

import android.webkit.WebView
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Carries the reader's spot from a link preview into the page that opens the
 * same link, so Open here does not start at the top. The spot survives a
 * reflow at another width: the element at the top edge (by its path from the
 * body) and how far into it, plus the share of the page as a fallback.
 */
object ScrollHandover {
    /** The preview's spot as JSON, or null at the top: nothing to carry. */
    suspend fun anchor(view: WebView): String? =
        evaluate(view, CAPTURE)?.takeUnless { it == "null" || it.isBlank() }

    /** Scrolls [view] to [anchor]. */
    suspend fun apply(view: WebView, anchor: String) {
        evaluate(view, "($APPLY)($anchor)")
    }

    private suspend fun evaluate(view: WebView, script: String): String? =
        suspendCancellableCoroutine { cont ->
            view.evaluateJavascript(script) { result -> if (cont.isActive) cont.resume(result) }
        }

    private val CAPTURE = """
        (() => {
          const root = document.scrollingElement || document.documentElement;
          const max = root.scrollHeight - innerHeight;
          if (scrollY < 4 || max <= 0) return null;
          const top = 8;
          const el = document.elementFromPoint(innerWidth / 2, top);
          const anchor = { ratio: scrollY / max, top: top, path: null, frac: 0 };
          if (el && document.body && document.body.contains(el)) {
            const path = [];
            let n = el;
            while (n && n !== document.body) {
              const p = n.parentElement;
              if (!p) break;
              path.unshift(Array.prototype.indexOf.call(p.children, n));
              n = p;
            }
            if (n === document.body) {
              const r = el.getBoundingClientRect();
              anchor.path = path;
              anchor.frac = r.height > 0 ? (top - r.top) / r.height : 0;
            }
          }
          return anchor;
        })()
    """.trimIndent()

    private val APPLY = """
        (a) => {
          const root = document.scrollingElement || document.documentElement;
          const max = Math.max(0, root.scrollHeight - innerHeight);
          let y = null;
          if (a.path && document.body) {
            let n = document.body;
            for (const i of a.path) { n = n ? n.children[i] : null; }
            if (n) {
              const r = n.getBoundingClientRect();
              if (r.width > 0 || r.height > 0) {
                y = r.top + scrollY + a.frac * r.height - a.top;
              }
            }
          }
          if (y === null) y = a.ratio * max;
          window.scrollTo(0, Math.max(0, Math.min(y, max)));
          return scrollY;
        }
    """.trimIndent()
}
