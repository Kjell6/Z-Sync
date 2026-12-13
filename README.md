# Tara Browser (formerly Z-Sync)

> **Z-Sync is now Tara Browser.** Same app, same developer, same accounts and data: only the name changed. Existing installs update normally.

> Tara Browser is not affiliated with, endorsed by, or an official product of Zen Browser.

<p align="center">
  <a href="https://apps.apple.com/app/id6804470330"><img alt="Download on the App Store" src="docs/images/app-store.svg" height="40"></a>
  <a href="https://play.google.com/store/apps/details?id=de.kjell.zencompanion"><img alt="Get it on Google Play" src="docs/images/google-play.svg" height="40"></a>
</p>

Tara Browser is a native iOS and Android app. It syncs your spaces, tabs, and essentials with Zen Browser over Firefox Sync.

<img src=".github/assets/spaces.png" alt="Tara Browser on iOS and Android" width="512">

## Share into a space

Share a link from another app and save it into a space as a pinned tab or a normal tab.

<img src=".github/assets/share.png" alt="Share a link into a space" width="360">

## Quick browser

Look something up in a small in-app browser without leaving Tara Browser.

<img src=".github/assets/quick-browser.png" alt="Quick browser" width="360">

## Repo

| Path | What |
| --- | --- |
| `ios/` | SwiftUI app (`ios/project.yml` → XcodeGen) |
| `android/` | Kotlin + Jetpack Compose |
| `shared/contract/` | Sync spec and golden JSON, no executable code |
| `store-listings/` | App Store and Play screenshots |
| `docs/` | The marketing site at z-sync.kjell.cc, uploaded to Cloudflare as-is. Hand-written HTML, CSS and one small script, no build step. Also holds `privacy.md`, the app's privacy policy. |

Maintained by one person.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## Community

Questions, ideas and general chat belong in [Discussions](https://github.com/Kjell6/Tara-Browser/discussions).
Use [Issues](https://github.com/Kjell6/Tara-Browser/issues) for concrete bugs and feature requests.

## Support

Tara Browser is free and ad-free. If you'd like to say thanks:

- [GitHub Sponsors](https://github.com/sponsors/Kjell6)
- [Buy Me a Coffee](https://buymeacoffee.com/kjell6)

## License

Copyright (c) 2026 Kjell Behrends. [GNU GPL v3](LICENSE). The Tara Browser name, logo and app icon are not covered by the license; forks must ship under their own name and icon. Details, and the MIT License of versions before 2 December 2026, are in [NOTICE.md](NOTICE.md).

Icons from Zen Browser are [MPL 2.0](https://www.mozilla.org/MPL/2.0/).

The bundled ad and tracker lists are [EasyList](https://easylist.to) and EasyPrivacy, dual-licensed under [GPLv3](https://www.gnu.org/licenses/gpl-3.0.html) and [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/); they are filtered by `scripts/content-blocking/update-blocklists.sh`, which keeps the lists' own headers and their domain rules.

Cookie banner handling uses DuckDuckGo's [autoconsent](https://github.com/duckduckgo/autoconsent), [MPL 2.0](https://www.mozilla.org/MPL/2.0/), built by `scripts/content-blocking/build-autoconsent.sh`.

[Privacy](docs/privacy.md)
