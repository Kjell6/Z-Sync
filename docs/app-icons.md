# Supporter app icons (iOS)

The extra app icons on the Support page (Settings → Support Tara Browser, iOS
18 and later). Any tip unlocks all of them. Android has no alternate icons.

## Where things live

| What | Where |
|---|---|
| Icon artwork, one Icon Composer bundle each | `ios/AppIcons/<Name>.icon` |
| Picture shown in the carousel (generated) | `ios/ZenCompanion/Supporter/IconPreviews.xcassets/<Name>.imageset` |
| List, order and titles | `AppIconChoice.extras` in `ios/ZenCompanion/Supporter/AppIconChoice.swift` |
| Which icons a build carries | `ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES` in `ios/project.yml` |

Every name starts with `AppIcon`, for example `AppIconGlow`. The primary icon
is `ios/AppIcon.icon`; its carousel picture is `AppIconDefault`.

Each bundle holds one finished, fully opaque 1024 × 1024 picture,
`Assets/Art.png`, with no glass effects of its own. iOS rounds the corners
itself, so the picture must fill the whole square: pictures exported with
their own rounded, transparent corners leave a light rim on the Home Screen.
For those, the corners and the outer 10 px were filled with the picture's own
edge colours.

Icons with a light background also have a Dark Mode picture,
`Assets/Art-dark.png`, with its own dark fill. In `icon.json` the layer then
lists both pictures under `image-name-specializations` (the plain one with no
`appearance`, the dark one with `"appearance": "dark"`) and has no
`image-name`: with `image-name` set, Icon Composer ignores the dark one. Plain
is only the primary icon's green, as a picture of its own: iOS darkens an
icon's background fill in Dark Mode, but not an opaque picture. The preview
script exports a light and a dark carousel picture for every icon.

## Swap an icon's artwork

1. Save the new square 1024 × 1024 PNG over
   `ios/AppIcons/<Name>.icon/Assets/Art.png` (or change the bundle in Icon
   Composer). It must have no transparent corners; extend the background
   into them first. If the icon has a Dark Mode picture (ASCII, Halftone,
   Spray, Glow), replace `Assets/Art-dark.png` the same way, or the old dark
   artwork stays.
2. `cd ios && swift scripts/make-icon-previews.swift`

## Add an icon

1. Copy an existing bundle to `ios/AppIcons/AppIcon<Name>.icon` and swap its
   artwork as above.
2. Add `extra("AppIcon<Name>", "<Title>")` to `AppIconChoice.extras`.
3. Add `AppIcon<Name>` to `ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES` in
   `ios/project.yml`.
4. `cd ios && xcodegen` (a new file), then run `SupporterStoreTests`: they fail
   when the list, `project.yml` and the pictures disagree.

To remove one, undo those steps and run the preview script again.

## Behaviour worth knowing

- Tips are consumables, so any amount can be given again. The unlock is a
  flag on the device. Finished tips stay in the Apple purchase history
  (`SKIncludeConsumableInAppPurchaseHistory`), so Restore finds an earlier tip
  on a new phone or after a reinstall. That needs iOS 18, so the Support row
  is hidden on iOS 17 (`SupporterStore.isAvailable`); the rest of the app
  still runs there.
- A refunded tip does not lock the icons again on a device that already
  unlocked them. Restore on a new phone or after a reinstall skips refunded
  tips, so a refunded tip alone does not unlock them there.

## Before release

- App Store Connect: six consumable in-app purchases
  `de.kjell.zencompanion.tip.1` … `.tip.6` (Small, Nice, Kind, Big, Generous,
  Huge Tip). Their names and prices come from App Store Connect;
  `ios/Config/Tips.storekit` mirrors them for local testing only.
- Debug-only extras never ship: the price preview shown when the products
  cannot load, and the "Reset (debug)" link.
