#!/usr/bin/env python3
"""Takes every store screenshot of Tara Browser, iPhone and Android.

    design/store-screenshots/run.py              everything
    design/store-screenshots/run.py ios          only iPhone
    design/store-screenshots/run.py android 2 5  only pictures 2 and 5 on Android

Pictures land in design/store-screenshots/out/. `--keep` leaves the simulator
and emulator running for the next run.
"""

import argparse
import pathlib
import sys

import android
import ios
import server

HERE = pathlib.Path(__file__).resolve().parent


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("what", nargs="*", help="ios, android and/or picture numbers; nothing means all")
    parser.add_argument("--keep", action="store_true", help="leave the simulator and emulator running")
    options = parser.parse_args()
    platforms = [w for w in options.what if w in ("ios", "android")] or ["ios", "android"]
    only = {w for w in options.what if w.isdigit()}
    if unknown := set(options.what) - set(platforms) - only:
        sys.exit(f"Unknown: {', '.join(sorted(unknown))}")

    work, out = HERE / ".work", HERE / "out"
    work.mkdir(exist_ok=True)
    _, authority = server.start(work)
    if "ios" in platforms:
        ios.take(out / "ios", authority, only, options.keep)
    if "android" in platforms:
        android.take(out / "android", only, options.keep)
    print(f"Done: {out}")


if __name__ == "__main__":
    main()
