package de.kjell.zencompanion.ui.screens

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.components.openURLExternally
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.util.FriendlyError
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

class FxAWebLogin(
    val email: String,
    val uid: String,
    val sessionToken: String,
    val keyFetchToken: String,
    val unwrapBKey: String,
)

/**
 * Port of `MozillaSignInView` + `FxAWebView`: official Mozilla accounts page +
 * WebChannel (same path as Firefox desktop). Direct POST /account/login is
 * blocked by Mozilla's CDN (HTTP 406), so the bridge replies like Firefox.
 */
object FxAWeb {
    /** True only for the real FxA auth origin: https, exact host, default port. */
    fun isAuthOrigin(uri: Uri?): Boolean =
        uri != null &&
            uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("accounts.firefox.com", ignoreCase = true) &&
            (uri.port == -1 || uri.port == 443)

    fun isAuthOrigin(url: String?): Boolean =
        url != null && isAuthOrigin(runCatching { Uri.parse(url) }.getOrNull())

    /**
     * Port of iOS `FxASocialAuth.shouldBlock`: Mozilla's Continue with
     * Google / Apple hosts. They can't complete a Sync sign-in in this
     * WebView, so they are never loaded and never handed to the browser.
     */
    fun isSocialAuth(uri: Uri?): Boolean = isSocialAuthHost(uri?.host)

    fun isSocialAuthHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "appleid.apple.com" || h.endsWith(".appleid.apple.com") ||
            h == "accounts.google.com" || h.endsWith(".accounts.google.com")
    }

    const val loginURL =
        "https://accounts.firefox.com/?service=sync&context=fx_desktop_v3&entrypoint=zencompanion&action=email"

    const val firefoxDesktopUA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:140.0) Gecko/20100101 Firefox/140.0"

    /**
     * The entire `bridgeJS` from MozillaSignInView.swift, verbatim except the
     * `post()` transport which targets the Android JavascriptInterface
     * (`AndroidBridge.fxa`) instead of `window.webkit.messageHandlers.fxa`,
     * plus a per-WebView `znonce` handshake: the Android interface is exposed
     * to every frame, so native only accepts messages stamped with the nonce
     * this script was injected with.
     */
    fun bridgeJS(ua: String, nonce: String): String = """
    (function() {
      if (window.__zencompanionBridge) return;
      window.__zencompanionBridge = true;
      window.__znonce = '$nonce';
      try {
        Object.defineProperty(navigator, 'userAgent', {
          get: function() { return '$ua'; }
        });
      } catch (e) {}

      function post(obj) {
        obj.znonce = window.__znonce;
        try { AndroidBridge.fxa(JSON.stringify(obj)); } catch (e) {}
      }

      function reply(message) {
        var payload = { id: 'account_updates', message: message };
        try {
          window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: payload }));
        } catch (e) {}
        try {
          window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', {
            detail: JSON.stringify(payload)
          }));
        } catch (e) {}
      }

      function flattenLogin(data) {
        if (!data) return null;
        var email = data.email || '';
        var uid = data.uid || '';
        var sessionToken = data.sessionToken || data.session_token || '';
        var keyFetchToken = data.keyFetchToken || data.key_fetch_token || '';
        var unwrapBKey = data.unwrapBKey || data.unwrap_b_key || '';
        if (!email || !uid || !sessionToken || !keyFetchToken || !unwrapBKey) return null;
        return {
          command: 'zencompanion:login',
          email: email,
          uid: uid,
          sessionToken: sessionToken,
          keyFetchToken: keyFetchToken,
          unwrapBKey: unwrapBKey
        };
      }

      function capture(data) {
        var flat = flattenLogin(data);
        if (!flat) return false;
        try { sessionStorage.setItem('zencompanion.login', JSON.stringify(flat)); } catch (e) {}
        post(flat);
        return true;
      }

      function replay() {
        try {
          var raw = sessionStorage.getItem('zencompanion.login');
          if (raw) post(JSON.parse(raw));
        } catch (e) {}
      }

      function handle(event) {
        var detail = event.detail;
        if (typeof detail === 'string') {
          try { detail = JSON.parse(detail); } catch (e) { return; }
        }
        if (!detail || detail.id !== 'account_updates' || !detail.message) return;
        var msg = detail.message;
        var command = msg.command || '';
        if (command === 'fxaccounts:fxa_status') {
          reply({
            command: command,
            messageId: msg.messageId,
            data: {
              signedInUser: null,
              clientId: (msg.data && msg.data.service) ? msg.data.service : 'sync',
              capabilities: {
                engines: ['addresses', 'creditcards'],
                choose_what_to_sync: false,
                pairing: false,
                multiService: false
              }
            }
          });
          replay();
          return;
        }
        if (command === 'fxaccounts:can_link_account') {
          reply({ command: command, messageId: msg.messageId, data: { ok: true } });
          return;
        }
        if (command === 'fxaccounts:login' || command === 'fxaccounts:verified' || command === 'fxaccounts:change_password' || command === 'fxaccount:change_password') {
          // Surface the wait-for-email state, but always capture the login:
          // after clicking the email link the page may redirect without
          // re-emitting a verified login, so dropping the tokens here would
          // leave the sheet stuck. /account/keys polling handles the rest.
          if (msg.data && msg.data.verified === false) {
            post({ command: 'zencompanion:unverified' });
          }
          capture(msg.data);
        }
      }

      window.addEventListener('WebChannelMessageToChrome', handle);
      document.addEventListener('WebChannelMessageToChrome', handle);
      replay();

      // Continue with Google / Apple cannot finish here: the provider pages
      // leave the auth host (and Google refuses embedded WebViews), and Sync
      // needs the account's own Mozilla password anyway. Same as iOS: hide
      // the buttons so nobody ends up in the external browser, signed in
      // there but never here.
      function zenHideSocial() {
        try {
          var buttons = document.querySelectorAll('button');
          for (var i = 0; i < buttons.length; i++) {
            var el = buttons[i];
            var label = (el.getAttribute('aria-label') || '').toLowerCase();
            var text = (el.innerText || el.textContent || '').toLowerCase();
            var html = (el.innerHTML || '').toLowerCase();
            // Mozilla wraps brand names in invisible bidi isolates
            // ("Continue with \u2068Google\u2069"); drop them before matching.
            var blob = (label + ' ' + text + ' ' + html).replace(/[\u200e\u200f\u2066-\u2069]/g, '');
            text = text.replace(/[\u200e\u200f\u2066-\u2069]/g, '');
            var social = /continue with apple|continue with google|sign in with apple|sign in with google/.test(blob);
            if (!social && /apple|google/.test(blob) && text.replace(/\s+/g, '') === '') social = true;
            var w = el.offsetWidth, h = el.offsetHeight;
            if (!social && w >= 52 && w <= 72 && h >= 52 && h <= 72) social = true;
            if (!social) continue;
            var parent = el.parentElement;
            try { el.remove(); } catch (err) {}
            if (parent && parent.children && parent.children.length === 0) {
              try { parent.remove(); } catch (err2) {}
            }
          }
        } catch (err) {}
      }
      window.__zenHideSocial = zenHideSocial;
      zenHideSocial();
      var socialTicks = 0;
      var socialIv = setInterval(function() {
        zenHideSocial();
        if (++socialTicks > 80) clearInterval(socialIv);
      }, 250);
      try {
        new MutationObserver(zenHideSocial).observe(document.documentElement, {
          childList: true,
          subtree: true,
          attributes: true
        });
      } catch (err) {}

      // Passkey sign-in cannot work in this embedded WebView: platform
      // passkeys need an app<->accounts.firefox.com association, and
      // Mozilla's AASA/assetlinks do not list this app. Hide the CTA so
      // nobody lands in a dead end.
      function zenHidePasskeys() {
        try {
          var nodes = document.querySelectorAll('button, a');
          for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            var text = (el.innerText || el.textContent || '').toLowerCase();
            var html = el.innerHTML || '';
            // Text covers most locales; the passkey icon path covers the rest.
            var passkey = /passkey/.test(text) ||
              html.indexOf('M5.625 9.063') >= 0 ||
              html.indexOf('M4.627 4.774') >= 0;
            if (!passkey) continue;
            var container = el.parentElement;
            var root = container ? container.parentElement : null;
            try { el.remove(); } catch (err) {}
            var removedContainer = false;
            if (container && container.children.length === 0) {
              try { container.remove(); removedContainer = true; } catch (err2) {}
            }
            if (removedContainer && root && root.querySelectorAll('button, a, input').length === 0) {
              try { root.remove(); } catch (err3) {}
            }
          }
          // Drop an orphaned "or" divider once every alternative button is gone.
          var lines = document.querySelectorAll('div.flex-1.h-px');
          for (var j = 0; j < lines.length; j++) {
            var divider = lines[j].parentElement;
            var box = divider ? divider.parentElement : null;
            if (!box || box.querySelector('button, a')) continue;
            try { divider.remove(); } catch (err4) {}
            if (box.children.length === 0) {
              try { box.remove(); } catch (err5) {}
            }
          }
        } catch (err) {}
      }
      window.__zenHidePasskeys = zenHidePasskeys;
      zenHidePasskeys();
      var passkeyTicks = 0;
      var passkeyIv = setInterval(function() {
        zenHidePasskeys();
        if (++passkeyTicks > 80) clearInterval(passkeyIv);
      }, 250);
      try {
        new MutationObserver(zenHidePasskeys).observe(document.documentElement, {
          childList: true,
          subtree: true,
          attributes: true
        });
      } catch (err) {}
    })();
    """.trimIndent()

    /**
     * Port of the `didFinish` replay snippet (message handler renamed),
     * nonce-tagged. Only `window.__znonce` is used — no literal fallback, so
     * a page where the bridge was never injected cannot stamp valid messages.
     */
    fun replayJS(): String =
        "try { var r = sessionStorage.getItem('zencompanion.login'); if (r) { var o = JSON.parse(r); o.znonce = window.__znonce; AndroidBridge.fxa(JSON.stringify(o)); } } catch (e) {} " +
            "try { window.__zenHidePasskeys && window.__zenHidePasskeys(); } catch (e) {} " +
            "try { window.__zenHideSocial && window.__zenHideSocial(); } catch (e) {}"

    /**
     * Signs the sign-in page out for good: its cookies and its local storage
     * outlive the sheet, and without this the next sign-in would silently
     * reuse the previous Mozilla web session.
     *
     * Only the sign-in page's own web data goes. Android's cookie jar is
     * process-wide and shared with the mini-browser, so the jar is not
     * cleared: every cookie and site login of every other site stays exactly
     * where it is. The WebView's cache and form data are application-wide as
     * well, so they stay too.
     */
    fun wipeWebSession() {
        val cookies = CookieManager.getInstance()
        // Read what the sign-in page would send, then expire exactly those
        // cookies by name. A domain cookie (`.firefox.com`) needs the
        // `Domain` attribute again to be reached; one set without it — a
        // `__Host-` cookie included — is only matched without it.
        signInCookieURLs.forEach { url ->
            expiringCookieLines(cookies.getCookie(url), signInCookieDomains).forEach { line ->
                cookies.setCookie(url, line)
            }
        }
        cookies.flush()
        signInOrigins.forEach { WebStorage.getInstance().deleteOrigin(it) }
        lastWebView?.let { web ->
            Handler(Looper.getMainLooper()).post {
                web.clearHistory()
                web.clearSslPreferences()
                lastWebView = null
            }
        }
    }

    /** The URLs the sign-in page runs on. Cookies are read and expired there. */
    private val signInCookieURLs = listOf("https://accounts.firefox.com/")

    /** Parent domains whose cookies the sign-in page also reads and sets. */
    private val signInCookieDomains = listOf(".firefox.com")

    /** The origins whose local storage belongs to the sign-in page. */
    private val signInOrigins = listOf("https://accounts.firefox.com")

    @Volatile
    internal var lastWebView: WebView? = null
}

/**
 * The `Set-Cookie` lines that expire every cookie named in a `Cookie` header:
 * one for the origin itself, and one per [domains] entry for the cookies the
 * page also sets on a parent domain. Both carry `Secure` because the origins
 * are https and a `__Host-`/`__Secure-` prefixed cookie is refused without
 * it; `Domain` is left off the origin line for the same reason (`__Host-`
 * cookies reject any `Domain`).
 *
 * Names only: a cookie's value is never read back out or written anywhere.
 */
internal fun expiringCookieLines(
    cookieHeader: String?,
    domains: List<String> = emptyList(),
): List<String> {
    val names = cookieHeader.orEmpty()
        .split(';')
        .mapNotNull { part -> part.substringBefore('=').trim().ifEmpty { null } }
        .distinct()
    return names.flatMap { name ->
        buildList {
            add("$name=; Max-Age=0; Path=/; Secure")
            domains.forEach { domain -> add("$name=; Max-Age=0; Path=/; Secure; Domain=$domain") }
        }
    }
}

/** Parses one bridge message exactly like the Swift Coordinator did. */
internal fun parseBridgeMessage(json: String): FxAWebLogin? {
    val body = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val command = body.optString("command")
    if (command == "zencompanion:unverified") return null
    if (command != "zencompanion:login" &&
        command != "fxaccounts:login" &&
        command != "fxaccounts:verified" &&
        command != "fxaccounts:change_password" &&
        command != "fxaccount:change_password"
    ) {
        return null
    }
    val data = body.optJSONObject("data") ?: body
    fun str(key: String, altKey: String? = null): String? {
        if (!data.has(key) || data.isNull(key)) {
            altKey?.let { a ->
                if (data.has(a) && !data.isNull(a)) {
                    val w = data.optString(a)
                    if (w.isNotEmpty()) return w
                }
            }
            return null
        }
        val v = data.optString(key)
        if (v.isNotEmpty()) return v
        altKey?.let { a ->
            val w = data.optString(a)
            if (w.isNotEmpty()) return w
        }
        return null
    }
    val email = str("email") ?: return null
    val uid = str("uid") ?: return null
    val session = str("sessionToken", "session_token") ?: return null
    val keyFetch = str("keyFetchToken", "key_fetch_token") ?: return null
    val unwrap = str("unwrapBKey", "unwrap_b_key") ?: return null
    return FxAWebLogin(email, uid, session, keyFetch, unwrap)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MozillaSignInScreen(
    onFinishLogin: suspend (FxAWebLogin) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = LocalZenColors.current
    var pending by remember { mutableStateOf<FxAWebLogin?>(null) }
    var finishing by remember { mutableStateOf(false) }
    // The friendly line for a failed finish, kept as the string's id so it is
    // read in composition; a WebView load error carries its own text.
    var errorRes by remember { mutableStateOf<Int?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var unverifiedHint by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cancelText = stringResource(R.string.common_cancel)
    val confirmText = stringResource(R.string.signin_confirm)
    val unverifiedText = stringResource(R.string.signin_unverified_hint)

    suspend fun finish(login: FxAWebLogin) {
        if (finishing) return
        finishing = true
        errorRes = null
        errorText = null
        unverifiedHint = false
        runCatching { onFinishLogin(login) }
            .onSuccess {
                // The app now holds its own copy of the session; don't leave
                // the page's copy in this WebView's on-disk storage.
                WebStorage.getInstance().deleteOrigin("https://accounts.firefox.com")
            }
            .onFailure { e ->
                finishing = false
                // One friendly line; HTTP bodies and server detail stay in the log.
                errorRes = FriendlyError.messageRes(e)
            }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color(0xFFFBFBFC)),
    ) {
        // Material 3 Full-Screen Header Bar: Close left; Confirm checkmark right when pending login exists
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = { if (!finishing) onCancel() },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = cancelText,
                    tint = androidx.compose.ui.graphics.Color(0xFF2B2A33),
                )
            }

            if (pending != null && !finishing) {
                IconButton(
                    onClick = { pending?.let { scope.launch { finish(it) } } },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = confirmText,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Box(Modifier.weight(1f)) {
            AndroidView(
                factory = { context ->
                    // Per-WebView handshake secret: the JavascriptInterface is
                    // reachable from every frame, so bridge messages must carry
                    // this nonce to be accepted by the native side.
                    val bridgeNonce = UUID.randomUUID().toString()
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(Color.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = FxAWeb.firefoxDesktopUA
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun fxa(json: String) {
                                    Handler(Looper.getMainLooper()).post {
                                        val body = runCatching { JSONObject(json) }.getOrNull() ?: return@post
                                        // Silent drop: anything that did not come
                                        // from the injected bridge JS is hostile.
                                        if (body.optString("znonce") != bridgeNonce) return@post
                                        if (body.optString("command") == "zencompanion:unverified") {
                                            unverifiedHint = true
                                            return@post
                                        }
                                        parseBridgeMessage(json)?.let { login ->
                                            unverifiedHint = false
                                            pending = login
                                            // Port of iOS behavior: the sheet closes
                                            // itself as soon as the WebChannel delivers
                                            // the login — no manual checkmark tap. The
                                            // checkmark stays as a fallback if the
                                            // auto-finish fails.
                                            scope.launch { finish(login) }
                                        }
                                    }
                                }
                            },
                            "AndroidBridge",
                        )
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                if (FxAWeb.isSocialAuth(request.url)) return true
                                if (!request.isForMainFrame) return false
                                if (FxAWeb.isAuthOrigin(request.url)) return false
                                // Off-host navigations must never load inside the
                                // auth WebView; user-initiated ones go external.
                                if (request.hasGesture()) openURLExternally(view.context, request.url)
                                return true
                            }

                            override fun onPageStarted(
                                view: WebView,
                                url: String?,
                                favicon: android.graphics.Bitmap?,
                            ) {
                                // Document-start bridge (port of the WKUserScript
                                // atDocumentStart injection): answers the page's
                                // `fxaccounts:fxa_status` WebChannel request. The
                                // `__zencompanionBridge` guard makes re-injection a
                                // no-op, so this is safe on every navigation.
                                if (FxAWeb.isAuthOrigin(url)) {
                                    view.evaluateJavascript(
                                        FxAWeb.bridgeJS(FxAWeb.firefoxDesktopUA, bridgeNonce),
                                        null,
                                    )
                                }
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                // Replay and page-constant hiding only run on the
                                // auth host; other pages get no bridge interaction.
                                if (FxAWeb.isAuthOrigin(url)) {
                                    view.evaluateJavascript(FxAWeb.replayJS(), null)
                                }
                            }

                            override fun onReceivedError(
                                view: WebView,
                                errorCode: Int,
                                description: String?,
                                failingUrl: String?,
                            ) {
                                if (failingUrl == view.url) errorText = description
                            }
                        }
                        webChromeClient = WebChromeClient()
                        loadUrl(FxAWeb.loginURL)
                        FxAWeb.lastWebView = this
                    }
                },
                update = {},
                modifier = Modifier.fillMaxSize(),
            )

            if (finishing) {
                // Non-blocking top pill (port of the iOS "finishing" capsule):
                // the page must stay interactive so the confirmation code can
                // still be entered while /account/keys polling waits for it.
                // A full-screen scrim here would freeze a first login.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .background(
                                androidx.compose.ui.graphics.Color.White,
                                RoundedCornerShape(percent = 50),
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ZenLoadingIndicator(
                            // The pill is white in both modes: the light accent.
                            color = de.kjell.zencompanion.ui.theme.AccentLight,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.signin_finishing),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.ink.copy(alpha = 0.75f),
                        )
                    }
                }
            }

            val errorMessage = errorText ?: errorRes?.let { stringResource(it) }
            if (unverifiedHint || errorMessage != null) {
                Column(
                    // Pinned under the header bar so the keyboard never
                    // pushes it over the page's input fields.
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (unverifiedHint) {
                        NoticeBubble(
                            text = unverifiedText,
                            bubbleColor = HintBubbleBlue12,
                            borderColor = androidx.compose.ui.graphics.Color(0xFF0060DF).copy(alpha = 0.35f),
                            onClose = { unverifiedHint = false },
                        )
                    }
                    errorMessage?.let { text ->
                        NoticeBubble(
                            text = text,
                            bubbleColor = ErrorBubbleRed12,
                            borderColor = androidx.compose.ui.graphics.Color(0xFFE03D33).copy(alpha = 0.35f),
                            onClose = {
                                errorRes = null
                                errorText = null
                            },
                        )
                    }
                }
            }
        }
    }
}

private val ErrorBubbleRed12 = androidx.compose.ui.graphics.Color(0xFFE03D33).copy(alpha = 0.12f)
private val HintBubbleBlue12 = androidx.compose.ui.graphics.Color(0xFF0060DF).copy(alpha = 0.12f)

/** Opaque notice bubble with a close button, pinned under the header. */
@Composable
private fun NoticeBubble(
    text: String,
    bubbleColor: androidx.compose.ui.graphics.Color,
    borderColor: androidx.compose.ui.graphics.Color,
    onClose: () -> Unit,
) {
    val closeText = stringResource(R.string.common_close)
    androidx.compose.material3.Surface(
        shape = RoundedCornerShape(12.dp),
        color = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .background(bubbleColor, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onClose,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = closeText,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Icon-only toolbar button: native IconButton (48dp target + ripple). */
@Composable
internal fun ToolbarIcon(
    resId: Int,
    label: String,
    modifier: Modifier = Modifier,
    tintOverride: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    val colors = LocalZenColors.current
    androidx.compose.material3.IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
    ) {
        Image(
            painter = painterResource(resId),
            contentDescription = label,
            colorFilter = ColorFilter.tint(tintOverride ?: colors.ink),
            modifier = Modifier.size(22.dp),
        )
    }
}
