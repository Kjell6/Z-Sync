"""Takes the iPhone screenshots on a simulator of its own."""

import json
import pathlib
import subprocess
import time

import share

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUNDLE = "de.kjell.zencompanion"
NAME = "Tara Screenshots"
MODEL = "iPhone 17"

# File name, scene in StoreScreenshots.swift.
SCENES = [
    ("1-browser", "browser"),
    ("2-tabs", "tabs"),
    ("3-spaces", "spaces"),
    ("4-search", "search"),
    ("5-peek", "peek"),
    ("7-bookmarks", "bookmarks"),
    # Last: the next start would show a way back to Safari in the status bar.
    ("6-share", "share"),
]


def run(*args: str, **kwargs) -> str:
    done = subprocess.run(args, capture_output=True, text=True, **kwargs)
    if done.returncode:
        output = done.stdout + done.stderr
        # xcodebuild buries the reason under pages of compiler calls.
        errors = [line for line in output.splitlines() if "error:" in line]
        raise SystemExit(f"{' '.join(args[:5])} … failed:\n" + ("\n".join(errors) or output[-3000:]))
    return done.stdout.strip()


def simctl(*args: str) -> str:
    return run("xcrun", "simctl", *args)


def devices() -> list[dict]:
    listed = json.loads(simctl("list", "devices", "-j"))["devices"]
    return [d for group in listed.values() for d in group if d["name"] == NAME]


def delete_simulator() -> None:
    for device in devices():
        subprocess.run(["xcrun", "simctl", "shutdown", device["udid"]], capture_output=True)
        simctl("delete", device["udid"])


def boot(authority: pathlib.Path) -> str:
    found = devices()
    udid = found[0]["udid"] if found else simctl("create", NAME, MODEL)
    if not found or found[0]["state"] != "Booted":
        simctl("boot", udid)
    simctl("bootstatus", udid)
    if not found:
        # English with a 9:41 clock and an English keyboard, whatever the Mac
        # speaks. Read once at start, so the new simulator starts again.
        for key, value in (("AppleLanguages", ["en-US"]), ("AppleKeyboards", ["en_US@sw=QWERTY;hw=Automatic"])):
            simctl("spawn", udid, "defaults", "write", "-g", key, "-array", *value)
        simctl("spawn", udid, "defaults", "write", "-g", "AppleLocale", "-string", "en_US")
        simctl("shutdown", udid)
        simctl("boot", udid)
        simctl("bootstatus", udid)
    simctl("ui", udid, "appearance", "light")
    simctl("status_bar", udid, "override", "--time", "9:41", "--dataNetwork", "wifi", "--wifiMode", "active",
           "--wifiBars", "3", "--cellularMode", "active", "--cellularBars", "4",
           "--batteryState", "discharging", "--batteryLevel", "100")
    simctl("keychain", udid, "add-root-cert", str(authority))
    # The keyboard's "slide to type" introduction would cover the keys.
    simctl("spawn", udid, "defaults", "write", "com.apple.keyboard.preferences",
           "DidShowContinuousPathIntroduction", "-bool", "true")
    return udid


def build_and_install(udid: str) -> None:
    derived = HERE / ".work" / "ios"
    print("Building the iOS app …", flush=True)
    run("xcodebuild", "build", "-scheme", "ZenCompanion", "-configuration", "Debug", "-quiet",
        "-destination", f"platform=iOS Simulator,id={udid}", "-derivedDataPath", str(derived), cwd=ROOT / "ios")
    simctl("install", udid, str(derived / "Build/Products/Debug-iphonesimulator/ZenCompanion.app"))


def show(udid: str, scene: str) -> None:
    """Starts the app on a scene and waits until it says the scene is up."""
    data = pathlib.Path(simctl("get_app_container", udid, BUNDLE, "data"))
    ready = data / "Library/Caches/store-screenshot-ready"
    # One left from the last run would end the wait before the scene is up.
    ready.unlink(missing_ok=True)
    simctl("launch", "--terminate-running-process", udid, BUNDLE, "-storeScreenshot", scene)
    for _ in range(3000):
        time.sleep(0.1)
        if ready.exists() and ready.read_text() == scene:
            return
    raise SystemExit(f"The app did not get '{scene}' on screen in time, or its sample data or a page failed.")


def take(out: pathlib.Path, authority: pathlib.Path, only: set[str], keep: bool) -> None:
    out.mkdir(parents=True, exist_ok=True)
    try:
        udid = boot(authority)
        build_and_install(udid)
        for name, scene in SCENES:
            if only and name.split("-")[0] not in only:
                continue
            show(udid, scene)
            target = out / f"{name}.png"
            if scene == "share":
                # Safari would otherwise show a way back to Tara in the status bar.
                simctl("terminate", udid, BUNDLE)
                share.take(udid, target)
            else:
                simctl("io", udid, "screenshot", "--type=png", "--mask=ignored", str(target))
            print(f"  iOS {name}", flush=True)
    finally:
        if not keep:
            delete_simulator()
