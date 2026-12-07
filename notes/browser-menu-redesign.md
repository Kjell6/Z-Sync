# Browser menu and Site Settings — design notes

Status: **Phase 1 (menu + Site Settings), long-press Reload and permissions-after-request are implemented in PR #131** on iOS and Android. Essentials are built (see `implementation-brief.md`); bookmarks and onboarding are still pending. iOS and Android ship together (see `AGENTS.md`).

Visual handoff: [`browser-menu-redesign.html`](browser-menu-redesign.html).
> Consolidated implementation brief: [`implementation-brief.md`](implementation-brief.md). It covers Phase 1 (menu + Site Settings), removals, Android native direction, and Essentials.


The reference is the interactive mockup shown in the thread: a phone with the page menu and the Site Settings subpage, with a “Heute / Vorschlag” switch.

## Page menu

Final order, top to bottom:

1. **Downloads**
2. **Site Settings**
3. **Send to Device** — its own group, between the two other groups
4. **Copy Link · Reader · Translate page** — one group
5. **Tiles: Find · Share · Pin**

Rules:

- **Remove “Open”** (open in external browser). Z-Sync is meant to be the browser itself.
- **Find stays a tile.** No History entry in the menu.
- **No blocking banner** in the menu. Status and controls live in Site Settings.
- **Remove Request Desktop Site and Page Zoom** from the menu; they move to Site Settings.
- **Keep Page** row stays conditional (only when “Keep only chosen pages” is on). Its place in the new order is still open — probably the first row of the Copy/Reader/Translate group.
- **Reader stays visible always.** Hiding it is off the table. It stays tappable as today (no greyed state): on both platforms the row is disabled only while the article is being extracted or no page URL exists, and a page without an article shows the "no article" notice.
- **Three tiles**, equal width. Share stays a tile.
- **Android:** the Print row was removed from the browser menu; whether it comes back is the user's call.

## Site Settings

Same in-panel page as today (header with back chevron, title and host), with these changes:

- **Blocking status is merged into the blocking card.** It is no longer a banner and no longer tappable to restore the page.
  - The count becomes a supporting line under “Block ads and trackers”: `142 blocked on this page`.
  - If the count is 0, the line is hidden or says something neutral (open).
- **Ads + trackers are one setting** for the site: `Block ads and trackers` with one switch. Internally it maps to both site overrides (`.ads` and `.trackers`).
- **Cookie banners** stay a separate row with the mode (`Decline`).
- **Request Desktop Site, Page Zoom and Translate this site** move into one card (“This Site”).
- **Permissions (Camera, Microphone, Location) get their own card**, and only appear when this site has actually asked for at least one of them.
- **Footer** stays: `Only for <host>. To change blocking everywhere, open Settings.`
- **Card style:** the same flat 20-pt card as the menu (`menuCard`), no rim, no 16-pt lift card. The subpage currently mixes a 16-pt rim card with naked rows; that goes away. Every group is a card, including permissions and translation.

### Permissions visibility

The store today records only the answer (`nil` = ask, allow, block), not whether the site ever asked. To hide the group until something was requested, the store needs to remember “asked” per kind per host. Private pages keep it in memory only, like their answers.

## Pressed states

Current press feedback looks wrong in two places:

- **Tiles (Find/Share/Pin):** the pressed fill is a rectangle behind the tile and does not follow the tile’s corner radius. The fill must be clipped to the tile’s own shape (20-pt continuous corner).
- **Address-bar glyphs (back, reload):** pressing shows a 10-pt rounded square inside the capsule bar. Use a capsule/circle matching the control, or no fill — only opacity/scale. Not a small square.

Same class of issue for rows at the card’s rounded ends: a press fill must not square off the card.

## Long-press Reload

Long-press on the reload button (true long press, ~0.5 s; a normal tap still reloads) opens a context menu:

- **Hard Reload** — bypass the cache.
  - iOS: `WKWebView.reloadFromOrigin()`.
  - Android: no direct equivalent; clear the cache or set `LOAD_NO_CACHE` for the reload and restore afterwards. Verify what actually refetches.
- **Reload without Blocking** — one-off reload of this page with content blocking off. Reuse the existing temporary path (`showingOriginal` / `reloadForBlocking()`), not a per-site switch.

This replaces the temporary “restore original page” action that the old banner offered.

## Open / not decided

- Address-bar **shield with the blocked count**, tapping opens Site Settings. Nice shortcut, not agreed.
- **Clear Website Data** and **Reset Site Settings** for one site, at the bottom of Site Settings. Today clearing data is global in Settings.
- Keep Page placement in the new menu order.
- Copy under the status line when nothing was blocked.

## Implementation map (when we build it)

- `ios/ZenCompanion/Browser/MiniBrowserChrome.swift` — menu content, tiles, site settings page, `CardPressStyle`, `GlyphPressStyle`.
- `ios/ZenCompanion/Browser/ContentBlocking/ContentBlockingViews.swift` — `SiteSettingsControls`, `BlockingSwitches`, permission rows.
- `ios/ZenCompanion/Browser/MiniBrowserModel.swift` — reload actions, temporary blocking bypass.
- `android/app/src/main/java/de/kjell/zencompanion/ui/screens/MiniBrowserBar.kt` — `ExpandedMenu`, `SiteSettingsMenuPage`, dock/press indication.
- `android/app/src/main/java/de/kjell/zencompanion/ui/browser/MiniBrowserViewModel.kt` — reload actions.
- `android/app/src/main/java/de/kjell/zencompanion/data/SitePermissions.kt` — “asked” state.
