import AVFAudio
import WebKit

/// Keeps a page's sound and video going when the app is not in front.
///
/// The app declares the `audio` background mode, so WebKit may keep a playing
/// media element alive after the app goes to the background. Two things are
/// needed for that: an audio session category that allows playback while the
/// app is in the background, and a page that does not believe it went away —
/// most sites (YouTube above all) pause their player themselves as soon as
/// `document.visibilityState` turns `"hidden"`.
enum BackgroundPlayback {
    /// The app's session category, set once at launch. Nothing is activated
    /// here: WebKit activates the session when a page actually plays, so merely
    /// opening the app leaves any music from another app playing.
    static func configureAudioSession() {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, options: [])
    }

    /// The page flags and the visibility script, for a configuration this app
    /// builds. WebKit's own popup configurations are left as they are; popups
    /// that we create go through here as well (see `MiniBrowserWebDriver`).
    static func apply(to configuration: WKWebViewConfiguration) {
        // Inline playback, so a video keeps its own player instead of taking
        // over the screen, and so it can enter Picture in Picture.
        configuration.allowsInlineMediaPlayback = true
        // The native player's Picture in Picture button. Leaving the app during
        // a fullscreen video is the system's own automatic-PiP setting.
        configuration.allowsPictureInPictureMediaPlayback = true
        configuration.allowsAirPlayForMediaPlayback = true
        addScript(to: configuration.userContentController)
    }

    /// Also called again wherever the controller's scripts are cleared.
    static func addScript(to controller: WKUserContentController) {
        controller.addUserScript(WKUserScript(
            source: visibilityScript,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: false,
            in: .page
        ))
    }

    /// The page always sees itself in the foreground: the properties read
    /// `"visible"` and the change events stop right at the window, before any
    /// listener the page put on `document` or `window` can pause a player.
    static let visibilityScript = #"""
    (function () {
      if (window.__zenBackgroundPlayback) return;
      window.__zenBackgroundPlayback = true;

      function hide(receiver, name, value) {
        try {
          Object.defineProperty(receiver, name, {
            configurable: true,
            enumerable: true,
            get: function () { return value; }
          });
        } catch (error) {}
      }

      hide(Document.prototype, 'hidden', false);
      hide(Document.prototype, 'visibilityState', 'visible');
      hide(Document.prototype, 'webkitHidden', false);
      hide(Document.prototype, 'webkitVisibilityState', 'visible');
      hide(document, 'hidden', false);
      hide(document, 'visibilityState', 'visible');
      hide(document, 'webkitHidden', false);
      hide(document, 'webkitVisibilityState', 'visible');

      function swallow(event) { event.stopImmediatePropagation(); }

      window.addEventListener('visibilitychange', swallow, true);
      window.addEventListener('webkitvisibilitychange', swallow, true);
      document.addEventListener('visibilitychange', swallow, true);
      document.addEventListener('webkitvisibilitychange', swallow, true);
    })();
    """#
}
