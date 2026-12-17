# Store screenshots

One command takes every picture for the App Store and Google Play:

    design/store-screenshots/run.py

The pictures land in `out/ios` and `out/android`. A full run takes about twelve
minutes. Run it again after any design change; nothing has to be set up by hand.

    run.py ios            only iPhone
    run.py android 2 5    only pictures 2 and 5 on Android
    run.py ios --keep     leave the simulator running for the next run

Needs Xcode, `xcodegen`, the Android SDK with the AVD `Galaxy_S25_API_34`,
`openssl` and an internet connection (for the sites' icons).

| File | Shows |
| --- | --- |
| `1-browser` | the browser on rumlune.com |
| `2-tabs` | the tab switcher with four pages |
| `3-spaces` | the space "Personal", folder closed |
| `4-search` | the empty search with the keyboard |
| `5-peek` | a link's preview |
| `6-share` | the share sheet |
| `7-bookmarks` | Tara Bookmarks, one folder open |

## How it works

- Both apps have a debug-only `StoreScreenshots` (`StoreScreenshots.swift`,
  `StoreScreenshots.kt`). Started with a scene name, it resets the state, loads
  the sample data (`DemoCatalog`), opens the scene and writes a file once it is
  ready. The script waits for that file. Release builds do not start it.
- iPhone: a temporary simulator ("Tara Screenshots") that is deleted afterwards.
  The share sheet is the real one, opened in Safari by `share-driver/`.
- Android: a temporary twin of the emulator `Galaxy_S25_API_34` on port 5584,
  deleted afterwards. It can run next to the normal one. The app on it is a
  build of its own, `de.kjell.zencompanion.screenshots`.
- `server.py` serves `pages/` on this Mac under the pages' own addresses. The
  addresses are made up and nothing is online.

A new picture: add a scene to `StoreScreenshots` on both platforms and one line
to `SCENES` in `ios.py` and `android.py`.

## Demo pages

Names, text and code of the four pages are our own.

Photos are under the [Unsplash License](https://unsplash.com/license) (free for
commercial use, no credit needed). It does not cover rights in the furniture or
buildings shown.

| File | Source |
| --- | --- |
| `rumlune.com/hero.jpg` | https://unsplash.com/photos/a-modern-sleek-olive-green-chair-on-a-brown-background-_yhw5nnyYBg |
| `rumlune.com/small.jpg` | https://unsplash.com/photos/a-unique-sculptural-armchair-with-rounded-forms-dJgFoSzEf6s |
| `rumlune.com/article.jpg` | https://unsplash.com/photos/a-living-room-with-two-chairs-and-a-table-IS1I2fW-Jqg |
| `okerlo.com/ochre.jpg` | https://unsplash.com/photos/round-brown-wooden-top-and-black-base-chair-on-yellow-background-OB2F6CsMva8 |
| `bordlune.com/table.jpg` | https://unsplash.com/photos/a-unique-orange-table-sits-alone-j1VJF7tBvyo |
| `bordlune.com/side.jpg` | https://unsplash.com/photos/a-modern-orange-table-stands-against-a-dark-backdrop-wo6qGPIZ5nw |
| `avenhus.com/house.jpg` | https://unsplash.com/photos/futuristic-white-building-on-a-flowery-dune-by-the-ocean-oIliMT4WMB8 |
| `avenhus.com/shelf.jpg` | https://unsplash.com/photos/a-room-with-shelves-a-lamp-and-a-vase-UoHkhcE0BK4 |
| `avenhus.com/sofa.jpg` | https://unsplash.com/photos/a-modern-peach-sofa-with-pillows-in-a-room-in2D_wh4sq8 |

Fonts: Urbanist, Source Serif 4, Instrument Serif and Unbounded from Google
Fonts, SIL OFL 1.1.
