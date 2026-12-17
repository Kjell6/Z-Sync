"""Picture 7 on the iPhone: Tara's share sheet over Safari."""

import pathlib
import shutil
import subprocess

HERE = pathlib.Path(__file__).resolve().parent


def take(udid: str, target: pathlib.Path) -> None:
    project = HERE / ".work" / "share-driver"
    result = HERE / ".work" / "share.xcresult"
    exported = HERE / ".work" / "share"
    shutil.copytree(HERE / "share-driver", project, dirs_exist_ok=True)
    for old in (result, exported):
        shutil.rmtree(old, ignore_errors=True)

    def step(*args: str) -> None:
        done = subprocess.run(args, cwd=project, capture_output=True, text=True)
        if done.returncode:
            (HERE / ".work" / "share.log").write_text(done.stdout + done.stderr)
            raise SystemExit(f"The share sheet did not come up, see {HERE}/.work/share.log")

    step("xcodegen", "--quiet")
    step("xcodebuild", "test", "-scheme", "ShareDriver", "-destination", f"platform=iOS Simulator,id={udid}",
         "-derivedDataPath", str(HERE / ".work" / "share-build"), "-resultBundlePath", str(result))
    step("xcrun", "xcresulttool", "export", "attachments", "--path", str(result), "--output-path", str(exported))
    pictures = sorted(exported.glob("*.png"), key=lambda p: p.stat().st_size)
    if not pictures:
        raise SystemExit("The share sheet's picture is missing.")
    shutil.copyfile(pictures[-1], target)
