# Pending approvals: password manager and passkeys

Status as of 2026-12-12. Site-matched password suggestions and passkeys in the
mini-browser wait on two outside approvals. All code that can exist without them
is already merged (#98, #101). **When one arrives, do only the steps under it —
nothing needs to be built, researched or re-implemented.** Reply on issue #96
once a platform works.

| Platform | Approval | Status |
|---|---|---|
| iOS | Apple `com.apple.developer.web-browser` (default-browser entitlement) | Requested around 2026-11-17, pending |
| Android | Google Password Manager privileged-browser access | Requested 2026-11-21, pending (Google usually answers within 10 business days) |

## iOS — when Apple grants the entitlement

1. Do step 2 of "Default browser on iOS" in `docs/release.md`: add
   `com.apple.developer.web-browser` = `true` to
   `ios/ZenCompanion/ZenCompanion.entitlements` **and** to the
   `entitlements.properties` block in `ios/project.yml`, re-issue the
   provisioning profile, build and install on the iPhone.
2. Check in the mini-browser: a login field shows the saved login for that site
   in the QuickType bar, and a passkey sign-in (e.g. Google account,
   webauthn.io) works.
3. Check More → Share on a web app such as squoosh.app: the sheet offers "Add to
   Home Screen" (issue #205). The share sheet already gets the web view; the
   system hides the action until the entitlement is signed in. Android has its
   own version and waits for nothing.
4. If passkeys still fail, also ask Apple for
   `com.apple.developer.web-browser.public-key-credential` (some browser
   developers report needing it on top).

No Swift change is needed: the system turns all of this on by itself once the
entitlement is signed in. Without it, the keyboard only shows a bare
"Passwords" key and WebAuthn in a WKWebView is refused. Do not add the
entitlement before it is granted: automatic signing fails and the app no longer
builds for a device.

## Android — when Google approves the app

1. Passkeys are an opt-in Settings toggle ("Passkeys (experimental)",
   `BrowserSettings.getBrowserPasskeys`, off by default) so password managers
   that already trust the app, such as Bitwarden, work today. When Google
   approves the app, flip the switch's default to on: change the `false` default
   in `BrowserSettings.getBrowserPasskeys` to `true`. The browser-mode WebAuthn
   call (`WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER`) and the
   `CREDENTIAL_MANAGER_SET_ORIGIN` permission in the manifest are already in
   place.
2. Check on Android 14+ with a current WebView: webauthn.io → Register, then
   Authenticate, using Google Password Manager.
3. Update the status table above.

It is off by default until then on purpose: with it on but no approval from
Google, sites offer passkeys and every attempt fails for Google Password Manager
users, which reads as "broken, try again".
Password suggestions are not affected; they already work through Android's
autofill.

The request goes through Google's form linked from
<https://developer.android.com/identity/sign-in/privileged-apps>. It needs the
package name `de.kjell.zencompanion` and the SHA-256 of the **Play App Signing**
certificate (Play Console → App integrity → App signing), not the local upload
key. Bitwarden, 1Password and other managers keep their own lists of trusted
browsers; some (Bitwarden) let the user trust an unknown browser on first use.
