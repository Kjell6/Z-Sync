# AGENTS.md

Tara Browser syncs Zen Browser spaces, tabs and essentials: SwiftUI in `ios/`,
Kotlin/Compose in `android/`. `shared/contract/` is the sync contract — spec and
golden JSON only, never code.

The app is called Tara Browser (formerly Z-Sync). The rename is visual only:
user-facing text says Tara Browser in full sentences and wherever the app is
introduced, and just "Tara" in short labels and titles ("Tara Bookmarks"), on
the home screen/launcher and next to system UI that already says "Tara". But
everything that could change behavior keeps the old name: the
`zencompanion` bundle/package ids, `CFBundleName`, the `Z-Sync/1.0` User-Agent
sent to Mozilla, the `zsync://` link scheme (shipped; `tara://` is accepted
alongside it), `ZSYNC_*` env vars, the `zsync-` content-rule-list ids and
build tooling. The GitHub repo is `Kjell6/Tara-Browser` (renamed from
`Kjell6/Z-Sync`, which redirects; never create a new repo of that name) and
release APKs are `Tara-Browser-<version>.apk`, signed with the same key.

## Rules

- Platform parity: a feature change lands on iOS and Android in the same piece
  of work.
- English only, no localizations.
- Store releases only on the maintainer's explicit go for that release, with
  the scripts in `docs/release.md` (they upload the build and What's New,
  nothing else). Never keystores, Team IDs, `.p8` files or store credentials
  in git.
- `ios/ZenCompanion.xcodeproj` is hand-maintained: `xcodegen` only when files or
  targets change.

## Testing

Run the full test suite only once a piece of work is complete:

    cd ios && xcodebuild test -scheme ZenCompanion -destination 'platform=iOS Simulator,name=iPhone 17'
    cd android && ./gradlew testDebugUnitTest

Runs on one simulator kill each other's test host (signal term/kill in a random
test), so when another session may be testing, use a simulator of your own:
`xcrun simctl create <name> "iPhone 17"`, then
`-destination 'platform=iOS Simulator,id=<udid>'`, and delete it afterwards.

## Elsewhere

Versions, upload flow and demo access: `docs/release.md`.
