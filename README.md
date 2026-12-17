<p align="center">
  <img src=".github/assets/icon.png" alt="" width="128">
</p>

<h1 align="center">Tara Browser<br><sub>(formerly Z-Sync)</sub></h1>

<p align="center">
  <b>Your calm way across the web.</b><br>
  A calm, private browser for iPhone and Android, with your Zen Browser spaces, tabs and bookmarks built in.
</p>

<p align="center">
  <sub>Tara Browser is not affiliated with, endorsed by, or an official product of Zen Browser.</sub>
</p>

<p align="center">
  <a href="https://apps.apple.com/app/id6804470330"><img alt="Download on the App Store" src="docs/images/app-store.svg" width="168"></a>
  &nbsp;
  <a href="https://play.google.com/store/apps/details?id=de.kjell.zencompanion"><img alt="Get it on Google Play" src="docs/images/google-play.svg" width="189"></a>
</p>

<p align="center">
  ★★★★★ <b>4.8</b> from 66 ratings · <b>1,000+</b> downloads · free, no ads
</p>

<p align="center">
  <img src=".github/assets/screenshots.png" alt="Tara Browser on iPhone: a website, the tab overview with the Archive, Zen spaces, and search" width="800">
</p>

## What it does

**Fewer ads, no trackers.** Tara blocks ads and trackers and answers cookie banners for you. Change it any time, for every site or just one.

**Tabs tidy up on their own.** Tabs you haven't looked at in a while move to the Archive. You choose when, from 12 hours to a month, or never.

**Everything in sync with Zen.** Your spaces, pinned tabs, essentials and bookmarks from Zen. Tabs you pin on your phone show up in Zen too. Sign in with the Mozilla account you already use, with no server of ours in between.

**More to discover.**
- Long-press a link to preview it
- Bookmarks in the side drawer
- Essentials: your top sites, one tap away
- Familiar gestures: swipe the address bar
- DuckDuckGo, Google, Ecosia, Brave, Bing or your own search engine

## What people say

<table>
  <tr>
    <td width="50%">“After having landed on Zen browser as my Arc replacement, I was lacking the seamlessness that Arc mobile used to provide. Now I have that same experience … using Tara! 😍”<br><sub>★★★★★ App Store</sub></td>
    <td width="50%">“Clean app. Started using Zen as an alternate to Arc on desktop and this ties with it! Compared to Arc on mobile, this is way better!”<br><sub>★★★★★ Google Play</sub></td>
  </tr>
  <tr>
    <td>“An excellent app with wonderful animations and a smooth user experience. The developer is actively adding useful features, and every update feels very polished.”<br><sub>★★★★★ App Store</sub></td>
    <td>“BEAUTIFUL 😍 I thought it would take forever for Zen Mobile to become a reality, but here it is and it’s far more visually stunning than I anticipated.”<br><sub>★★★★★ Google Play</sub></td>
  </tr>
</table>

## Support

Tara Browser is free, ad-free and made by one person. If you’d like to say thanks: a tip in the iOS app comes with new app icons, or use [GitHub Sponsors](https://github.com/sponsors/Kjell6) or [Buy Me a Coffee](https://buymeacoffee.com/kjell6).

## Community

Questions, ideas and general chat belong in [Discussions](https://github.com/Kjell6/Tara-Browser/discussions). Use [Issues](https://github.com/Kjell6/Tara-Browser/issues) for concrete bugs and feature requests. To contribute code, see [CONTRIBUTING.md](CONTRIBUTING.md).

## Repo

| Path | What |
| --- | --- |
| `ios/` | SwiftUI app (`ios/project.yml` → XcodeGen) |
| `android/` | Kotlin + Jetpack Compose |
| `shared/contract/` | Sync spec and golden JSON, no executable code |
| `store-listings/` | App Store and Play screenshots |
| `docs/` | The website, hand-written HTML and CSS without a build step, and `privacy.md`, the app's privacy policy |

## License

Copyright (c) 2026 Kjell Behrends. [GNU GPL v3](LICENSE). The Tara Browser name, logo and app icon are not covered by the license; forks must ship under their own name and icon. Details, and the MIT License of versions before 2 December 2026, are in [NOTICE.md](NOTICE.md).

Icons from Zen Browser are [MPL 2.0](https://www.mozilla.org/MPL/2.0/). The bundled ad and tracker lists are [EasyList](https://easylist.to) and EasyPrivacy, dual-licensed under [GPLv3](https://www.gnu.org/licenses/gpl-3.0.html) and [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/); they are filtered by `scripts/content-blocking/update-blocklists.sh`, which keeps the lists' own headers and their domain rules. Cookie banner handling uses DuckDuckGo's [autoconsent](https://github.com/duckduckgo/autoconsent), [MPL 2.0](https://www.mozilla.org/MPL/2.0/), built by `scripts/content-blocking/build-autoconsent.sh`.

[Privacy](docs/privacy.md)
