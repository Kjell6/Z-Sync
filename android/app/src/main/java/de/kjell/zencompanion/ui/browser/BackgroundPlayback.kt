package de.kjell.zencompanion.ui.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.lang.ref.WeakReference

/** The name the page's script knows the media bridge by. */
internal const val MEDIA_BRIDGE_NAME = "ZSyncMedia"

/**
 * Makes a page believe it is always on screen, whatever the app is doing, and
 * reports whether it is playing something.
 *
 * Sites like YouTube stop their own playback as soon as `document.visibilityState`
 * becomes "hidden", which is what Android reports once the app leaves the
 * foreground. A browser keeps its page visible, so the page keeps its state:
 * `hidden` always answers false, `visibilityState` always "visible", and the
 * `visibilitychange` events stop at the browser's own capture listener instead
 * of reaching the page's.
 *
 * The playback events tell [BackgroundPlayback] whether a page still has sound,
 * so the app can hold a foreground service while it does. Added at document
 * start, so the page's own scripts never see a hidden document, and in every
 * frame.
 */
internal val MEDIA_BACKGROUND_SCRIPT = """
    (function () {
      try {
        var proto = Document.prototype;
        Object.defineProperty(proto, 'hidden', {
          configurable: true,
          get: function () { return false; }
        });
        Object.defineProperty(proto, 'visibilityState', {
          configurable: true,
          get: function () { return 'visible'; }
        });
        Object.defineProperty(proto, 'webkitHidden', {
          configurable: true,
          get: function () { return false; }
        });
        Object.defineProperty(proto, 'webkitVisibilityState', {
          configurable: true,
          get: function () { return 'visible'; }
        });
      } catch (e) {}
      // A capture listener on the way down runs before the page's own, and
      // stopImmediatePropagation keeps the event from ever reaching it.
      function swallow(event) { event.stopImmediatePropagation(); }
      ['visibilitychange', 'webkitvisibilitychange'].forEach(function (name) {
        window.addEventListener(name, swallow, true);
        document.addEventListener(name, swallow, true);
      });

      var last = null;
      function anyPlaying() {
        try {
          var media = document.querySelectorAll('video,audio');
          for (var i = 0; i < media.length; i++) {
            var m = media[i];
            if (!m.paused && !m.ended) return true;
          }
        } catch (e) {}
        return false;
      }
      function report() {
        var playing = anyPlaying();
        if (playing === last) return;
        last = playing;
        try {
          var bridge = window.$MEDIA_BRIDGE_NAME;
          if (bridge) bridge.onMediaState(playing, String(document.title || ''));
        } catch (e) {}
      }
      // Media events do not bubble, but their capture phase passes the document.
      ['play', 'playing', 'pause', 'ended', 'emptied'].forEach(function (name) {
        document.addEventListener(name, report, true);
      });
      document.addEventListener('DOMContentLoaded', report, true);
      // A player can fall silent without one of those events (a stalled stream,
      // a stopped live feed); a slow check keeps the service honest.
      setInterval(report, 5000);
    })()
""".trimIndent()

/**
 * Holds a foreground service while a page is playing, so a video or a radio
 * keeps running once the reader leaves the app, and keeps the WebView that owns
 * the sound for the notification's Pause action.
 *
 * Main thread only after the hop from the page's own thread in [report].
 */
internal object BackgroundPlayback {
    /** A paused page waits this long before its service goes: a seek is not a stop. */
    private const val STOP_DELAY_MS = 1_000L

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null

    /** The WebView whose page last reported sound, if any. */
    private var source: WeakReference<WebView>? = null
    private var started = false

    private val stop = Runnable { stopService() }

    /**
     * A page's answer: whether it still has something playing. The last answer
     * wins, which is the right one when one page or one frame changes state;
     * [STOP_DELAY_MS] rides out a pause that is only a moment between two
     * elements of the same player.
     */
    fun report(context: Context, view: WebView, playing: Boolean, title: String) {
        val app = context.applicationContext
        main.post {
            appContext = app
            if (playing) {
                source = WeakReference(view)
                main.removeCallbacks(stop)
                start(title)
            } else if (source?.get() === view) {
                main.removeCallbacks(stop)
                if (started) main.postDelayed(stop, STOP_DELAY_MS)
            }
        }
    }

    /** A page's WebView is gone: its sound is too. */
    fun released(view: WebView) {
        main.post {
            if (source?.get() !== view) return@post
            source = null
            main.removeCallbacks(stop)
            stopService()
        }
    }

    /** The notification's Pause action: the page's media stops, then the service. */
    fun pauseAll() {
        main.post {
            main.removeCallbacks(stop)
            source?.get()?.evaluateJavascript(PAUSE_ALL_SCRIPT, null)
            source = null
            stopService()
        }
    }

    private fun start(title: String) {
        val app = appContext ?: return
        if (started) return
        val intent = MediaPlaybackService.startIntent(app, title)
        // Playback starts from a tap, so the app is in the foreground; a start
        // the system still refuses (a moment's lag) is no reason to crash.
        try {
            ContextCompat.startForegroundService(app, intent)
            started = true
        } catch (e: Exception) {
            Log.w("BackgroundPlayback", "Could not start playback service", e)
        }
    }

    private fun stopService() {
        val app = appContext ?: return
        started = false
        runCatching { app.stopService(MediaPlaybackService.intent(app)) }
    }
}

/** Stops every media element in the page, the reader's Pause. */
internal const val PAUSE_ALL_SCRIPT =
    "document.querySelectorAll('video,audio').forEach(function (m) { m.pause(); })"

/** The page's side of [BackgroundPlayback]. Called on a WebView thread. */
internal class MediaBridge(
    private val context: Context,
    private val view: WebView,
) {
    @JavascriptInterface
    fun onMediaState(playing: Boolean, title: String) =
        BackgroundPlayback.report(context, view, playing, title)
}

/**
 * Whether a web video is on the whole screen, for Picture in Picture.
 *
 * A fullscreen video already sits on the window above the app, so the system's
 * PiP window shows exactly it; the activity only has to say that leaving the
 * app is allowed to put it there. Set from the browser's own fullscreen state.
 */
internal object PictureInPicture {
    var fullscreenVideoActive by mutableStateOf(false)
        private set

    fun fullscreenChanged(active: Boolean) {
        fullscreenVideoActive = active
    }
}
