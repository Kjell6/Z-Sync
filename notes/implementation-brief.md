# Implementation brief — browser menu, Site Settings, Essentials

Status: Phase 1 (browser menu, Site Settings), long-press Reload and permissions-after-request are **implemented in PR #131** on iOS and Android. Essentials are built (see below); bookmarks and onboarding are still pending. iOS and Android ship together.
Visuals: [`browser-menu-redesign.html`](browser-menu-redesign.html) (menu, Site Settings, pressed states, long-press) and [`essentials-settings.html`](essentials-settings.html) (Essentials subpage, grid rules).
Notes: [`browser-menu-redesign.md`](browser-menu-redesign.md).

## Phase 1 — Browser menu and Site Settings (built, PR #131)

### Page menu, top to bottom

1. **Downloads**
2. **Site Settings**
3. **Send to Device** — own group between the two other groups
4. **Copy Link · Reader · Translate page** — one group, same order
5. **Tiles: Find · Share · Pin** — three equal tiles

Rules:

- Remove the **Open** tile (open in external browser). Z-Sync is the browser.
- Remove the **blocking status card** from the menu.
- Remove **Request Desktop Site** and **Page Zoom** from the menu.
- No **History** entry in the menu.
- **Find** stays a tile. **Reader** stays visible and tappable as today (no greyed state); on both platforms the row is disabled only while the article is being extracted or no page URL exists, and a page without an article shows the "no article" notice. **Keep Page** remains conditional (`Keep only chosen pages`); placement is still open, likely first row of the Copy/Reader/Translate group.
- Minimal mode keeps its navigation row at the bottom of the panel (unchanged).

### Site Settings

Same in-panel page as today (header, title, host, back), new content:

- **Blocking status is merged into the blocking card**, as a supporting line under the setting: `142 blocked on this page`. No banner, no separate status card, no tap-to-restore banner action.
- **`Block ads and trackers`** is one per-site setting with one switch. It maps to both the `.ads` and `.trackers` site overrides.
- **`Cookie banners`** stays a separate row with its mode (`Decline`).
- **This Site** card: `Request Desktop Site`, `Page Zoom`, `Translate this site`.
- **Permissions** (Camera, Microphone, Location) are one card, and only visible after this site has actually asked for at least one of them. Needs an “asked” state per kind per host (see open questions).
- **Footer**: `Only for <host>. To change blocking everywhere, open Settings.`
- **Card style**: the menu’s flat 20-pt card (`menuCard`), no rim, same corner and fill everywhere. Remove the 16-pt rim card and the naked permission/translation rows.
- All settings here are **per site**.

### Pressed states (part of the menu polish)

- Tiles (Find/Share/Pin): pressed fill follows the tile’s own 20-pt corner; no rectangle behind the rounded tile.
- Address-bar glyphs (back, reload): use a capsule/circle matching the control, or no fill (opacity/scale only). Not a 10-pt rounded square.
- Row press fills must not square off the rounded ends of a card.

### Android — native only (hard requirement)

Build the new menu and Site Settings from **platform-native components**, not the custom `ZenMenuGroup` / custom menu chrome:

- A native **`ModalBottomSheet`** as the menu container (or confirm another native container).
- **`ListItem`** rows, `HorizontalDivider`, native `Switch`, native `RadioButton`/check rows, native **`DropdownMenu`** for pickers (container/source), native ripple/pressed indication.
- iOS keeps the custom glass panel; Android is allowed to look platform-native. Same information architecture and wording.

Confirm the Android container before building: native bottom sheet vs. keeping a glass panel with native rows.

## Removals (so the code can go)

- `Open` tile and its action; check whether `openCurrentInExternalBrowser` is used elsewhere before deleting the helper.
- The menu's blocking status card and its tap/restore behavior; the blocking model stays for Site Settings.
- Desktop/zoom rows in the menu; the model functions stay for Site Settings.
- The old Site Settings composites: 16-pt rim card, separate ads/trackers switches, naked permission rows, naked translation row.
- Menu strings that become unused (`browser.open_short`, `browser.open_in_browser`, etc. — verify usage first).
- On Android, the custom menu chrome used only by this screen; do not remove shared components still used elsewhere.
- No History menu entry exists; do not add one.

## Phase 2 — after Phase 1

Done in PR #131 (moved here from the list below): **Long-press Reload** with **Hard Reload** and **Reload without Blocking**, and **Permissions only after request** with the per-kind, per-host "asked" state (in memory only on private pages).

Still pending:

- **Bookmarks** (later) and the shared Save model.
- **Onboarding** for Essentials (later; sign-in to Zen happens there).
- Address-bar shield with the blocked count (idea, not agreed).
- Per-site **Clear Website Data** / **Reset Site Settings** (idea, not agreed).
- **Android:** the Print row was removed from the browser menu; whether it comes back is the user's call.

## Essentials (built)

Built on iOS and Android in the Essentials PR. What changed against the plan below:

- **Show in Search** switch at the top of the Essentials page (on by default). Off hides the row and the page menu tile.
- **Add Essential tile** in the page menu, left of Find, with a square-plus icon. It shows only while the row is on, the source is Custom, and the page is a normal (not private) web page. Tapping it again removes the page. This replaces the earlier "no Add to Essentials in the page menu" decision.
- The **+** tile on the settings page asks for an address and an optional name. Long-press on a custom tile: rename, move left/right, remove. The search layer offers only remove.
- Up to **20** custom essentials, kept on the phone. Duplicates are matched ignoring scheme, `www.`, trailing slash and fragment.
- The row shows while the field is empty **or still holds the page's own address**, so it also appears when editing the address of an open page.
- Zen syncs no container names: a container is labelled by the spaces that use it ("Work, Office"); the default bucket is "Default".
- Signed in with no choice yet, the source starts as **Synced from Zen**; signed out it is always Custom.
- Grid: at most 5 per row, rows as even as possible (`9 = 5+4`, `11 = 4+4+3`). A short last row keeps the columns.

### Original plan

- Essentials sit in the **search layer**: above the address field, below the suggestion list. They appear when the field is empty; **as soon as typing/suggestions appear, the essentials row disappears**.
- Grid: max **5** per row. `6 = 3+3`, `7 = 4+3`, `8 = 4+4`, `9 = 5+4`, `10 = 5+5`, 11+ balanced 4/5 columns. No horizontal scrolling. (You also said 3 rows at 9 is okay; the mock currently shows 5+4. Decide before building.)
- **Source lives in Settings**, not in the search overlay. The overlay only shows a static label.
- Settings subpage: **Preview** above **Source**.
  - Source order: **Custom** first, **Synced from Zen** below.
  - `Synced from Zen` is disabled/greyed when signed out; `Custom` is the default then.
  - When Zen is chosen and the sync is **container-specific**, a nested **Container** row appears under it (`Default` plus containers). When Zen shares one set across containers, hide the row.
  - `Custom` is the editable set: the local grid is labeled **Edit**, with the **+** tile. The plus exists only in Settings, not in the search layer; the search row shows the grid without it.
- Naming: **Custom** (chosen), **Synced from Zen**, **Container**, **Preview**/ **Edit**.
- Storage: Zen essentials come from the sidebar sync as **buckets per container** (`default` for spaces without a container). The synced pref `zen.workspaces.separate-essentials` decides shared vs per-container; the app resolves it via `isContainerSpecific`. They are **not per space**.
- Add flow (`Pin` vs `Bookmark` vs `Essential`):
  - `Pin` = tab in a Zen Space (synced).
  - `Bookmark` = saved link (Firefox or local; later).
  - `Essential` = a local bookmark shown in Search. Do **not** add a third save action now.
  - For now: only the **+** in Settings. When bookmarks land, the bookmark flow gets **Show in Search**; no separate “Add to Essentials” in the page menu. Zen is read-only, so a page action would only work for Custom anyway.
- Settings group placement: TBD after the settings reorg (Browser, Search, or Layout). The subpage stays the same.

## Open questions

- Android menu container: native `ModalBottomSheet` confirmed?
- Keep Page placement in the new menu.
- 9+ Essentials: `5+4` (two rows) vs three rows (`3+3+3`).
- Bookmark/Essential data model once bookmarks exist.
- Settings group placement.

## Files

- iOS: `ios/ZenCompanion/Browser/MiniBrowserChrome.swift`, `ContentBlocking/ContentBlockingViews.swift`, `MiniBrowserModel.swift`, `Localizable.xcstrings`.
- Android: `ui/screens/MiniBrowserBar.kt`, `ui/browser/MiniBrowserViewModel.kt`, `data/SitePermissions.kt`, strings.
- Tests: menu/site settings snapshots or UI checks on both platforms; signed-in and signed-out; shared vs per-container; a site with permissions.
