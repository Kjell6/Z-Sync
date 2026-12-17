"""Takes the Android screenshots on a temporary twin of the Galaxy S25 emulator.

The twin has the same hardware and starts empty, so every run begins from the
same place. It can run next to the normal emulator and is deleted afterwards.
"""

import os
import pathlib
import shutil
import subprocess
import time

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
AVD = "Galaxy_S25_API_34"
PACKAGE = "de.kjell.zencompanion.screenshots"
ACTIVITY = f"{PACKAGE}/de.kjell.zencompanion.MainActivity"
AVDS = HERE / ".work" / "avd"
PORT = "5584"
SERIAL = f"emulator-{PORT}"
KEYBOARD = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
SDK = pathlib.Path(
    os.environ.get("ANDROID_HOME") or "/opt/homebrew/share/android-commandlinetools"
)
ADB = str(SDK / "platform-tools" / "adb")

# File name, scene in StoreScreenshots.kt.
SCENES = [
    ("1-browser", "browser"),
    ("2-tabs", "tabs"),
    ("3-spaces", "spaces"),
    ("4-search", "search"),
    ("5-peek", "peek"),
    ("6-share", "share"),
    ("7-bookmarks", "bookmarks"),
]


def adb(serial: str, *args: str, check: bool = True) -> str:
    done = subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True)
    if check and done.returncode:
        raise SystemExit(f"adb {' '.join(args[:4])} … failed:\n{done.stdout[-2000:]}{done.stderr[-2000:]}")
    return done.stdout.strip()


def boot() -> None:
    if adb(SERIAL, "get-state", check=False) == "device":
        # Only the copy this script made, never someone else's on the same port.
        if str(AVDS) not in adb(SERIAL, "emu", "avd", "path", check=False):
            raise SystemExit(f"Another emulator runs as {SERIAL}. Stop it, or change PORT in android.py.")
        return
    print("Starting an Android emulator …", flush=True)
    delete_emulator()
    folder = AVDS / f"{AVD}.avd"
    folder.mkdir(parents=True)
    shutil.copy(pathlib.Path.home() / ".android/avd" / f"{AVD}.avd" / "config.ini", folder)
    (AVDS / f"{AVD}.ini").write_text(f"avd.ini.encoding=UTF-8\npath={folder}\ntarget=android-34\n")
    log = (HERE / ".work" / "emulator.log").open("w")
    emulator = subprocess.Popen(
        [str(SDK / "emulator" / "emulator"), "-avd", AVD, "-port", PORT, "-no-snapshot", "-no-audio"],
        env={**os.environ, "ANDROID_HOME": str(SDK), "ANDROID_SDK_ROOT": str(SDK), "ANDROID_AVD_HOME": str(AVDS)},
        stdout=log, stderr=log, start_new_session=True,
    )
    for _ in range(300):
        time.sleep(1)
        if emulator.poll() is not None:
            break
        if adb(SERIAL, "shell", "getprop", "sys.boot_completed", check=False) == "1":
            time.sleep(20)
            # On an empty phone these update themselves for minutes and slow everything down.
            for package in ("com.google.android.gms", "com.android.vending", "com.google.android.googlequicksearchbox"):
                adb(SERIAL, "shell", "pm", "disable-user", "--user", "0", package, check=False)
            return
    raise SystemExit(f"The emulator did not start, see {HERE}/.work/emulator.log")


def delete_emulator() -> None:
    if str(AVDS) in adb(SERIAL, "emu", "avd", "path", check=False):
        adb(SERIAL, "emu", "kill", check=False)
    for _ in range(30):
        if adb(SERIAL, "get-state", check=False) != "device":
            break
        time.sleep(1)
    time.sleep(3)
    shutil.rmtree(AVDS, ignore_errors=True)


def status_bar(serial: str) -> None:
    def demo(*extras: str) -> None:
        adb(serial, "shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", *extras)

    adb(serial, "shell", "settings", "put", "global", "sysui_demo_allowed", "1")
    demo("enter")
    demo("clock", "-e", "hhmm", "0941")
    demo("battery", "-e", "level", "100", "-e", "plugged", "false")
    demo("network", "-e", "wifi", "show", "-e", "level", "4", "-e", "fully", "true")
    demo("network", "-e", "mobile", "show", "-e", "datatype", "none", "-e", "level", "4", "-e", "fully", "true")
    demo("notifications", "-e", "visible", "false")


def build_and_install(serial: str) -> None:
    print("Building the Android app …", flush=True)
    done = subprocess.run(
        ["./gradlew", "-q", "assembleDebug", "-PstoreScreenshots"], cwd=ROOT / "android",
        env={**os.environ, "ANDROID_HOME": str(SDK)}, capture_output=True, text=True,
    )
    if done.returncode:
        raise SystemExit(done.stdout[-3000:] + done.stderr[-3000:])
    adb(serial, "install", "-r", "-g", str(ROOT / "android/app/build/outputs/apk/debug/app-debug.apk"))


def show(serial: str, scene: str) -> None:
    """Starts the app on a scene and waits until it says the scene is up."""
    adb(serial, "shell", "am", "force-stop", PACKAGE)
    adb(serial, "shell", "run-as", PACKAGE, "rm", "-rf", "no_backup/open_pages", "cache/store-screenshot-ready")
    adb(serial, "shell", "am", "start", "-n", ACTIVITY, "--es", "storeScreenshot", scene)
    for _ in range(600):
        time.sleep(0.5)
        if adb(serial, "shell", "run-as", PACKAGE, "cat", "cache/store-screenshot-ready", check=False) == scene:
            return
    raise SystemExit(f"The app did not get '{scene}' on screen in time, or its sample data or a page failed.")


def take(out: pathlib.Path, only: set[str], keep: bool) -> None:
    out.mkdir(parents=True, exist_ok=True)
    try:
        boot()
        build_and_install(SERIAL)
        adb(SERIAL, "reverse", "tcp:8765", "tcp:8765")
        adb(SERIAL, "shell", "cmd", "uimode", "night", "no")
        # Test tools swap the keyboard for one that stays hidden.
        adb(SERIAL, "shell", "ime", "enable", KEYBOARD)
        adb(SERIAL, "shell", "ime", "set", KEYBOARD)
        # A first start loads the icons; no picture is taken of it.
        show(SERIAL, "bookmarks")
        for name, scene in SCENES:
            if only and name.split("-")[0] not in only:
                continue
            show(SERIAL, scene)
            status_bar(SERIAL)
            time.sleep(1)
            done = subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True)
            if done.returncode or not done.stdout.startswith(b"\x89PNG"):
                raise SystemExit(f"No picture of {name}: {done.stderr.decode(errors='replace')[-500:]}")
            (out / f"{name}.png").write_bytes(done.stdout)
            print(f"  Android {name}", flush=True)
    finally:
        if not keep:
            delete_emulator()
