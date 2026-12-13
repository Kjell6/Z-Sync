# Supporter app icons (iOS)

The extra app icons on the Support page (Settings → Support Tara Browser, iOS
18 and later). Any tip unlocks all of them. Android has no alternate icons.

## Where things live

| What | Where |
|---|---|
| Icon artwork, one Icon Composer bundle each | `ios/AppIcons/<Name>.icon` |
| Picture shown in the carousel (generated) | `ios/ZenCompanion/Supporter/IconPreviews.xcassets/<Name>.imageset`; placeholders in `PlaceholderIconPreviews.xcassets` |
| List, order and titles | `AppIconChoice.all` in `ios/ZenCompanion/Supporter/AppIconChoice.swift` |
| Which icons a build carries | `ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES` in `ios/project.yml` (Debug and Release) |

Every name starts with `AppIcon`, for example `AppIconMidnight`. The primary
icon is `ios/AppIcon.icon`; its carousel picture is `AppIconDefault`.

Final icons (`AppIconChoice.final`): Midnight, Paper, Clay, Ocean.
Placeholders (`AppIconChoice.placeholders`): Plum, Aurora, Ember, Dusk. They
show in Debug builds only; Release leaves them out of the alternate icon list
and excludes their bundles and pictures (`EXCLUDED_SOURCE_FILE_NAMES` in
`project.yml`). The script knows them as `placeholderNames`.

## Swap an icon's artwork

1. Open `ios/AppIcons/<Name>.icon` in Icon Composer and change it, or replace
   the bundle with a new one of the same name.
2. Remove that name from `icons` in `ios/scripts/make-icon-art.swift`, so the
   script no longer generates it and cannot overwrite your version.
3. `cd ios && swift scripts/make-icon-art.swift --previews`

`--previews` only exports the carousel pictures. Without it the script also
rebuilds every icon still listed in `icons` from the primary icon's art and
overwrites those bundles. It reads that art from the layer file named in
`sourceSVG`; if `AppIcon.icon` is re-saved under another layer name, update
that line.

## Add an icon

1. Save it from Icon Composer as `ios/AppIcons/AppIcon<Name>.icon`.
2. `cd ios && swift scripts/make-icon-art.swift --previews`
3. Add `extra("AppIcon<Name>", "<Title>")` to `AppIconChoice.final`.
4. Add `AppIcon<Name>` to `ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES` in
   `ios/project.yml`, under Debug and Release.
5. `cd ios && xcodegen` (a new file), then run `SupporterStoreTests`: they fail
   when the list, `project.yml` and the pictures disagree.

## Remove a placeholder

Delete its `.icon` bundle, its line in `AppIconChoice.placeholders`, its
name in `project.yml` (Debug list and `EXCLUDED_SOURCE_FILE_NAMES`) and in
`icons` and `placeholderNames` in `scripts/make-icon-art.swift`, then run the script with
`--previews` and `xcodegen`.

## Behaviour worth knowing

- Tips are consumables, so any amount can be given again. The unlock is a
  flag on the device. Finished tips stay in the Apple purchase history
  (`SKIncludeConsumableInAppPurchaseHistory`), so Restore finds an earlier tip
  on a new phone or after a reinstall. That needs iOS 18, so the Support row
  is hidden on iOS 17 (`SupporterStore.isAvailable`); the rest of the app
  still runs there.
- A refunded tip does not lock the icons again.

## Before release

- App Store Connect: six consumable in-app purchases
  `de.kjell.zencompanion.tip.1` … `.tip.6` (Small, Nice, Kind, Big, Generous,
  Huge Tip). Their names and prices come from App Store Connect;
  `ios/Config/Tips.storekit` mirrors them for local testing only.
- Debug-only extras never ship: the placeholder icons, the price preview
  shown when the products cannot load, and the "Reset (debug)" link.
