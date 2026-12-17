# Pending approvals: password manager and passkeys

Status as of 2026-12-16. Site-matched password suggestions and passkeys in the
mini-browser depend on two outside approvals. All code that can exist without them
is already merged (#98, #101). **When one arrives, do only the steps under it —
nothing needs to be built, researched or re-implemented.** Reply on issue #96
once a platform works.

| Platform | Approval | Status |
|---|---|---|
| iOS | Apple `com.apple.developer.web-browser` (default-browser entitlement) | **Granted 2026-12-16** for `de.kjell.zencompanion` (Development and App Store Connect profiles only, no Ad Hoc) |
| Android | Google Password Manager privileged-browser access | Requested 2026-11-21, pending (Google usually answers within 10 business days) |

## iOS — granted

The entitlement is in `ios/ZenCompanion/ZenCompanion.entitlements` and
`ios/project.yml`. Only the app has it, never the extensions.

The capability is switched on for the App ID since 2026-12-16 (Apple's developer
site → Identifiers → "Default Web Browser"; the App Store Connect API cannot do
it), and device builds sign with it.

Checked on an iPhone on 2026-12-16, with no further code: choosing Tara as the
default browser from its settings row, links from other apps, the saved login
for a site in the QuickType bar, and passkey sign-in. "Add to Home Screen" in
the share sheet showed up in the simulator. Passkeys need only this entitlement
on iOS; `com.apple.developer.web-browser.public-key-credential` is for macOS.

After the release that carries it, reply on issues #69, #96 and #205.

What the entitlement forbids, or App Review rejects: claiming universal links
for own domains (associated domains `applinks:`), and these Info.plist keys:
`NSPhotoLibraryUsageDescription`, `NSLocationAlways*UsageDescription`,
`NSHomeKitUsageDescription`, `NSBluetoothAlwaysUsageDescription`,
`NSHealth*UsageDescription`. The app uses none of them.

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
3. Show the passkey button in the Mozilla sign-in, as iOS does: turn on the same
   browser-mode WebAuthn support in that WebView (`MozillaSignInScreen.kt`),
   remove `zenHidePasskeys` there and the passkey block in `SignInHelpSheet.kt`.
   Mozilla asks for the account password after the passkey, because the Sync keys
   come from it; that is expected.
4. Update the status table above.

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
