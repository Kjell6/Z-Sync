# Releases

Store releases happen only when the maintainer says "go" for that release.
This file records **what is currently shipped, how to check it, and how a
release is shipped**, so any agent can answer "what does TestFlight have?"
without guessing.

## Current state

| Platform | Channel     | Version | Last build |
| -------- | ----------- | ------- | ---------- |
| iOS      | App Store   | 2.0     | 4 (in review) |
| iOS      | TestFlight  | 2.0     | 4          |
| Android  | Google Play | 2.0     | 16 (in review) |

Keep this table current when a build ships. iOS is the only platform using
TestFlight; Android goes straight to Google Play production.

## Where the version lives

`ios/project.yml` is the source of truth: `MARKETING_VERSION` is the marketing
version, `CURRENT_PROJECT_VERSION` the last known build. Both are mirrored into
`ios/ZenCompanion.xcodeproj/project.pbxproj` — keep the two in sync (edit the
pbxproj values by hand; a full `xcodegen` run rewrites every object id).

The upload script asks App Store Connect for the next free build number and
passes both values to `xcodebuild` as overrides, so a stale committed build
number cannot collide. A stale marketing version, though, silently proposes the
wrong release: if a dry run offers a version other than the one in the table
above, fix the repo instead of passing an override.

## Shipping a store release

The rules, set by the maintainer: a release uploads **only the build and the
What's New text**, nothing else (no name, description, keywords, URLs,
screenshots or review details). It is submitted for review at once and goes to
**100 % of users right after approval**: no phased release, no staged rollout,
no testing-track detour. Store-listing changes stay manual, in the consoles.

The scripts live outside the repo, next to the credentials, like
`testflight.sh`:

| Script | Credentials |
| ------ | ----------- |
| `~/.appstoreconnect/appstore_release.py` | `~/.appstoreconnect/` (API key, role App Manager) |
| `~/.play-publisher/play_release.py` | `~/.play-publisher/service-account.json` (Play release rights only, no store presence) |

Both take a snapshot of the store metadata before and after their writes and
stop before submitting if anything besides the build, What's New and the
release settings changed. Every write is appended to `release-log.txt` next to
each script. Run every step with `--dry-run` first.

Steps, from the main checkout (it has `ios/Config/Team.local.xcconfig` and
`android/keystore.properties`), on a clean, tagged `main`:

1. Write the notes: App Store What's New (at most 4000 characters) and Play
   release notes (at most 500), English only.
2. iOS: upload the build, then attach, set What's New and submit:

   ```sh
   cd ios && ~/.appstoreconnect/testflight.sh          # prints the build number
   ~/.appstoreconnect/appstore_release.py submit de.kjell.zencompanion <version> \
       --build <number> --whats-new <notes-file> --dry-run
   ~/.appstoreconnect/appstore_release.py submit de.kjell.zencompanion <version> \
       --build <number> --whats-new <notes-file>
   ```

3. Android: build the signed bundle and release it to production:

   ```sh
   cd android && ./gradlew bundleRelease
   ~/.play-publisher/play_release.py release --aab app/build/outputs/bundle/release/app-release.aab \
       --notes <notes-file> --name <version> --dry-run
   ~/.play-publisher/play_release.py release --aab app/build/outputs/bundle/release/app-release.aab \
       --notes <notes-file> --name <version>
   ```

4. GitHub: create the release with its notes, then attach the APK:

   ```sh
   gh release create v<version> --title <version> --notes-file <github-notes>
   android/scripts/upload-release-apk.sh v<version>
   ```

5. Update the table above.

Check without changing anything: `appstore_release.py status de.kjell.zencompanion <version>`
and `play_release.py status`.

## Shipping an iOS build to TestFlight

The pipeline lives outside this repo, on the maintainer's machine:

```sh
cd ios
~/.appstoreconnect/testflight.sh --dry-run   # app, version, next build number, group
~/.appstoreconnect/testflight.sh
```

The script archives, exports, uploads, waits for Apple's processing to reach
`VALID` and assigns the build to the beta group. Apple processing takes roughly
2–15 minutes. It refuses to run on an unclean working tree; commit the work
first (or pass `--dirty` only when the maintainer explicitly wants the working
state on a device).

## Demo access for App Review and Play

Reviewers cannot sign in with a Mozilla account that holds Zen data, so the app
has a hidden sample-data mode. Checked on a fresh install on both platforms
before 2.0:

1. Go through the welcome screens; on "Do you use Zen on your computer?" tap
   "I don't use Zen".
2. Open the spaces panel. iOS: open the tab overview, then tap the laptop
   icon at the bottom right. Android: the panel
   opens by itself after "Start browsing"; otherwise tap the handle on the
   right edge of the tab overview ("Show spaces").
3. Tap the bold text **"Your Zen spaces appear here"** five times within two
   seconds. Taps anywhere else do not count. Sample spaces appear under the
   banner "Sample data — not connected to a Mozilla account".
4. To leave: gear icon → Settings → Zen Sync → the red icon right of "Sample
   data" (no text label) → "Exit sample data".

Before each store submission, check that the review notes in App Store Connect
(App Review Information → Notes) and the Play Console app-access instructions
still match these steps. The App Store notes also explain sign-in under
Guideline 4.8 and the trademark disclaimer; keep those parts.

## Checking what is actually live

```sh
~/.appstoreconnect/asc.py builds 6804470330 1.6   # builds for a version, with state
~/.appstoreconnect/asc.py testers fa681e68-7a0f-4743-a085-7de203781a66   # group Internal
```

`6804470330` is the App Store Connect app id of Tara Browser
(`de.kjell.zencompanion`). Use `asc.py apps` when it is unknown.

## Default browser on iOS

**iOS cannot be selected as the default browser yet.** Apple only allows it for
apps that hold the `com.apple.developer.web-browser` entitlement, which the
developer account has to request; until it is granted, declaring `http`/`https`
URL types has no effect and the app is not offered as a browser. The code for
receiving a link is already in place, so the remaining work is configuration
and review.

Tara Browser's own link form works today, without the entitlement:
`tara://open?url=<percent-encoded address>`, e.g.
`tara://open?url=https%3A%2F%2Fexample.com%2Fpage`. In Shortcuts, use an
"Open URLs" action whose URL is `tara://open?url=` followed by the
URL-encoded address. The older `zsync://open?url=` form shipped in v1.6 and
must keep working for existing Shortcuts; both schemes are listed in
`ownLinkSchemes` (iOS) and `OWN_LINK_SCHEMES` (Android). Nothing else is accepted: another host or path, a missing
or extra parameter, and any target that is not `http`/`https` with a host are
ignored silently.

Remaining maintainer steps, in order:

1. Request the entitlement from Apple (done around 2026-11-17, pending):
   <https://developer.apple.com/contact/request/default-browser-entitlement/>.
   It is tied to the app's bundle id (`de.kjell.zencompanion`) and the team.
2. Add `com.apple.developer.web-browser` (Boolean, `true`) to the app's
   entitlements — both `ios/ZenCompanion/ZenCompanion.entitlements` and the
   `entitlements.properties` block in `ios/project.yml`, so a later `xcodegen`
   run keeps it. Re-issue the provisioning profile afterwards.
3. Done since 1.6: the `http` and `https` URL schemes are declared in
   `CFBundleURLTypes` in `ios/project.yml` and `ios/ZenCompanion/Info.plist`,
   so the build Apple looks at for the request already has them. They do
   nothing until the entitlement is granted. `HomeView` already routes
   `onOpenURL` links into the in-app browser.
4. Check Apple's requirements for default-browser apps before submitting:
   - **A text field for a URL on launch, or search tools.** Met: the app opens
     on the home screen, whose action bar has a search field, signed in or out;
     one tap opens the address field. With "Open app to" set to "New search",
     that search tab comes up at launch.
   - **Navigate directly to the URL it is given.** Met: an `http`/`https` link
     arriving through `onOpenURL` becomes a normal page in the in-app browser.
     A link the app itself sends out is recognised when iOS hands it back and
     opens in-app instead of being sent out again.
   - **No redirects to unexpected locations.** Met: only `http`/`https` links
     from another app are accepted, the address is opened like a typed one, and
     it is not rewritten or handed to another app.
5. Add a Settings row that opens the app's page in the Settings app, where the
   reader can pick the default browser (`UIApplication.openSettingsURLString`).

Until steps 1 and 2 are done, Tara Browser is not a selectable browser on iOS; only its
own `tara://open?url=` (and `zsync://open?url=`) links reach it.

## Password manager and passkeys in the browser

Site-matched password suggestions and passkeys in the mini-browser wait on two
outside approvals: Apple's default-browser entitlement and Google Password
Manager privileged-browser access. Status, dates and the exact steps for the
day one arrives: [pending-approvals.md](pending-approvals.md). Nothing needs to
be built, researched or re-implemented before then.

## Related

- Signing: the team id lives in the gitignored `ios/Config/Team.local.xcconfig`
  (see the `.example` next to it). A fresh worktree does not have it — copy it
  from the main checkout before building for a device.
- Waiting is not a step: the upload script blocks until the build is assigned,
  so there is no need to poll App Store Connect afterwards.
