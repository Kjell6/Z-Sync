# Content-blocking lists

The mini-browser's ad and tracker blocking is built from four EasyList-format
filter lists. Request blocking uses the domain rules (`||domain^`, with the
exceptions that undo them). "Hide ad spaces" additionally uses EasyList's plain
`##` element-hiding selectors and `#@#` exceptions; procedural rules and
scriptlets stay skipped. Everything else in a list is skipped. Which lists the
app knows about is the table at the top of `ContentBlocking.swift` (iOS) and
`ContentBlocking.kt` (Android) — one line per list.

A list is either **bundled** (shipped inside the app and refreshed daily) or
**runtime-only** (never shipped; downloaded on first use and then refreshed
daily). Nothing in this file changes how the lists are used: it documents where
each one comes from and under which license.

| List | Category | How it is used | License |
| --- | --- | --- | --- |
| EasyList | Ads | Bundled, refreshed daily | GPL-3.0 or later, and CC BY-SA 3.0 or later |
| EasyPrivacy | Trackers | Bundled, refreshed daily | GPL-3.0 or later, and CC BY-SA 3.0 or later |
| Peter Lowe's list | Ads | Runtime-only, refreshed daily | McRae GPL |
| HaGeZi Multi LIGHT (DNS) | Ads | Runtime-only, refreshed daily | GPL-3.0 |
| AdGuard Mobile Ads | Ads | Runtime-only, refreshed daily | GPL-3.0 |
| uBlock filters | Ads | Runtime-only, refreshed daily | GPL-3.0 |
| Regional lists (RU AdList, EasyList Germany, Liste FR, EasyList Spanish, EasyList China) | Ads | Optional (off by default), runtime-only, refreshed daily when enabled | GPL-3.0 / CC BY-SA 3.0 |

## EasyList and EasyPrivacy

- Sources: <https://easylist.to/easylist/easylist.txt> and
  <https://easylist.to/easylist/easyprivacy.txt>
- Project: <https://easylist.to>
- License: dual-licensed under
  [GPLv3](https://www.gnu.org/licenses/gpl-3.0.html) or later and
  [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/) or later.
- Bundled copies live in `ios/ZenCompanion/Browser/ContentBlocking/` and
  `android/app/src/main/assets/content-blocking/`, are trimmed by
  `scripts/content-blocking/update-blocklists.sh` (their own headers are kept),
  and are refreshed at runtime like every other list.
- Attribution: EasyList and EasyPrivacy are community-maintained lists
  (© The EasyList authors, <https://easylist.to>), used here under the dual
  license above.

## Peter Lowe's list

- Source: <https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&mimetype=plaintext>
- Homepage: <https://pgl.yoyo.org/adservers/>
- License: the [McRae General Public License](https://pgl.yoyo.org/license/),
  which forbids redistributing or using the work in any way that could be
  construed as making anybody money. Tara Browser has no revenue and does not ship
  the list, so it is only ever fetched at runtime, straight from the author's
  server, and kept in the app's own storage on the device.
- No ETag or version line: the list is downloaded in full when its daily check
  is due (~70 KB), and its compiled rule list is named by a hash of the rules
  (iOS) so a changed list is recompiled.
- Attribution: Peter Lowe's ad and tracking server list,
  © Peter Lowe, <https://pgl.yoyo.org/adservers/>.

## HaGeZi Multi LIGHT

- Source: <https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt>
- Project: <https://github.com/hagezi/dns-blocklists>
- License: [GPL-3.0](https://github.com/hagezi/dns-blocklists/blob/main/LICENSE).
  The list is fetched at runtime only and never bundled with the app; the source
  of the list is available at the project link above.
- The raw file carries an ETag, so the daily check is a plain 304 while nothing
  changed.
- Attribution: HaGeZi's Multi LIGHT blocklist, © HaGeZi,
  <https://github.com/hagezi/dns-blocklists>.

## What the app sends

Each download is a plain HTTPS request for one file, with `If-None-Match` /
`If-Modified-Since` when the previous copy is still there. It carries no page,
account or usage information; the host sees the request and your IP address.
See sections 5.4 and 6 of [privacy.md](privacy.md).
