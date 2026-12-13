# AGENTS.md

Tara Browser syncs Zen Browser spaces, tabs and essentials: SwiftUI in `ios/`,
Kotlin/Compose in `android/`. `shared/contract/` is the sync contract — spec and
golden JSON only, never code.

The app is called Tara Browser (formerly Z-Sync). The rename is visual only:
user-facing text says Tara Browser (home-screen/launcher label: just "Tara"),
but everything that could change behavior keeps the old name: the
`zencompanion` bundle/package ids, `CFBundleName`, the `Z-Sync/1.0` User-Agent
sent to Mozilla, the `zsync://` link scheme (shipped; `tara://` is accepted
alongside it), `ZSYNC_*` env vars, the `zsync-` content-rule-list ids, build
tooling and APK asset names, and the `Kjell6/Z-Sync` GitHub URLs (until the
repo is renamed).

## Rules

- Platform parity: a feature change lands on iOS and Android in the same piece
  of work.
- English only, no localizations.
- Releases are maintainer-only: no uploads, no version bumps, no keystores,
  Team IDs, `.p8` files or store credentials in git.
- `ios/ZenCompanion.xcodeproj` is hand-maintained: `xcodegen` only when files or
  targets change.

## Testing

Run the full test suite only once a piece of work is complete:

    cd ios && xcodebuild test -scheme ZenCompanion -destination 'platform=iOS Simulator,name=iPhone 17'
    cd android && ./gradlew testDebugUnitTest

## Elsewhere

Versions, upload flow and demo access: `docs/release.md`.
