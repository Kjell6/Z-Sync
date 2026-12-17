#!/bin/zsh
set -euo pipefail
# The update test before a Play upload: the exact bundle that goes to Play,
# installed over the APKs of the last releases, must start. 2.1 shipped a
# release-only crash at launch that debug builds and unit tests never showed.
#
#   android/scripts/update-test.sh                      # bundle from bundleRelease, last 2 releases
#   android/scripts/update-test.sh --releases 3
#   android/scripts/update-test.sh --aab path/to/app-release.aab
#
# For each of the last releases on GitHub (oldest first): a clean install of
# that APK, opened once with a page, then the candidate installed over it and
# opened. The chain is also run through all of them in order (2.0 → 2.1 →
# candidate), and the candidate alone as a fresh install. A release that itself
# crashes is reported, but only the candidate fails the run.
#
# What a script cannot see (tabs, settings and widgets surviving the update)
# stays a check by hand: docs/release.md.
#
# Requires:
#   - one booted emulator or device on adb (it erases the app's data there)
#   - android/keystore.properties: the candidate is signed with the release
#     key, so it installs over the GitHub APKs like the Play update does
#   - gh authenticated against this repo; java on PATH

die() { print -u2 -- "$1"; exit 1 }
# Pipes end in sed or tail, never head or grep -q: under pipefail the writer's
# SIGPIPE ends the whole run without a word.

RELEASES=2
AAB=""
while (( $# )); do
  case "$1" in
    --releases) RELEASES="${2:?--releases needs a number}"; shift 2 ;;
    --aab) AAB="${2:?--aab needs a path}"; shift 2 ;;
    *) die "Unknown option: $1" ;;
  esac
done

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ANDROID="$ROOT/android"
PKG="de.kjell.zencompanion"
EXPECTED_SIGNER="a939fff118b414c2defe2840655cce5b8c125cfc162b272972b84596efbb6d1d"
BUNDLETOOL_VERSION="1.18.3"
# bundletool is handed the upload key: only this exact jar runs.
BUNDLETOOL_SHA256="a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29"
WORK="$ANDROID/app/build/update-test"
[[ -n "$AAB" ]] || AAB="$ANDROID/app/build/outputs/bundle/release/app-release.aab"

REPO="$(git -C "$ROOT" remote get-url origin | sed -E 's#.*github\.com[:/]##; s#\.git$##')"

# --- preflight -------------------------------------------------------------

[[ -f "$AAB" ]] || die "No bundle at $AAB. Run ./gradlew bundleRelease first."
PROPS="$ANDROID/keystore.properties"
[[ -f "$PROPS" ]] || die "Missing android/keystore.properties: the candidate must carry the release key."
prop() { sed -n "s/^$1=//p" "$PROPS" | sed -n 1p }
KS="$(prop storeFile)"
KS="${KS/#\~/$HOME}"
[[ "$KS" == /* ]] || KS="$ANDROID/$KS"
[[ -f "$KS" ]] || die "Keystore $KS from keystore.properties does not exist."

command -v java >/dev/null || die "java is not on PATH."
command -v gh >/dev/null || die "gh (GitHub CLI) is not on PATH."
command -v adb >/dev/null || die "adb is not on PATH."
DEVICES=("${(@f)$(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')}")
[[ -n "${DEVICES[1]:-}" ]] || die "No booted emulator or device on adb. Start one, e.g.: emulator -avd PB_Test_Pixel8"
(( ${#DEVICES} == 1 )) || die "More than one device on adb (${DEVICES[*]}). Leave exactly one."
# Every adb call below goes to this one device, never to whatever is attached later.
export ANDROID_SERIAL="${DEVICES[1]}"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK" && -f "$ANDROID/local.properties" ]]; then
  SDK="$(sed -n 's/^sdk\.dir=//p' "$ANDROID/local.properties")"
fi
BUILD_TOOLS="$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -1)"
[[ -n "$BUILD_TOOLS" ]] || die "No Android build-tools found. Set ANDROID_HOME."

mkdir -p "$WORK"
BUNDLETOOL="$HOME/.cache/bundletool/bundletool-all-$BUNDLETOOL_VERSION.jar"
if [[ ! -f "$BUNDLETOOL" ]]; then
  mkdir -p "${BUNDLETOOL:h}"
  print -- "Downloading bundletool $BUNDLETOOL_VERSION …"
  curl -fsSL -o "$BUNDLETOOL.part" \
    "https://github.com/google/bundletool/releases/download/$BUNDLETOOL_VERSION/bundletool-all-$BUNDLETOOL_VERSION.jar"
  mv "$BUNDLETOOL.part" "$BUNDLETOOL"
fi
[[ "$(shasum -a 256 "$BUNDLETOOL" | cut -d' ' -f1)" == "$BUNDLETOOL_SHA256" ]] ||
  die "$BUNDLETOOL is not the bundletool $BUNDLETOOL_VERSION this script trusts. Delete it and run again."

# --- the candidate, from the bundle itself ---------------------------------

print -- "Candidate from $AAB …"
rm -rf "$WORK/candidate" "$WORK/candidate.apks"
java -jar "$BUNDLETOOL" build-apks --mode=universal --overwrite \
  --bundle="$AAB" --output="$WORK/candidate.apks" \
  --ks="$KS" --ks-pass="pass:$(prop storePassword)" \
  --ks-key-alias="$(prop keyAlias)" --key-pass="pass:$(prop keyPassword)" 2>&1 | grep -v '^WARNING' || true
unzip -q -o "$WORK/candidate.apks" universal.apk -d "$WORK/candidate"
CANDIDATE="$WORK/candidate/universal.apk"
[[ -f "$CANDIDATE" ]] || die "bundletool made no universal APK."

signed_by_release_key() {
  "$BUILD_TOOLS/apksigner" verify --print-certs "$1" 2>/dev/null |
    grep -ix "Signer #1 certificate SHA-256 digest: $EXPECTED_SIGNER" >/dev/null
}
badging() { "$BUILD_TOOLS/aapt2" dump badging "$1" | sed -n 1p }
version_of() { badging "$1" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" }
code_of() { badging "$1" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" }
CANDIDATE_VERSION="$(version_of "$CANDIDATE")"
CANDIDATE_CODE="$(code_of "$CANDIDATE")"
signed_by_release_key "$CANDIDATE" ||
  die "The candidate is not signed with the release key, so it would not install over a release."

# --- the last releases' APKs ------------------------------------------------

# Newest first from GitHub, then turned around so the chain runs in release order.
TAGS=("${(@f)$(gh release list -R "$REPO" --exclude-drafts --exclude-pre-releases --limit 20 \
  --json tagName --jq '.[].tagName' | grep -vx "v$CANDIDATE_VERSION" | sed -n "1,${RELEASES}p")}")
[[ -n "${TAGS[1]:-}" ]] || die "No earlier releases on GitHub."
TAGS=("${(Oa)TAGS[@]}")
PREVIOUS=()
for tag in "${TAGS[@]}"; do
  dir="$WORK/releases/$tag"
  apk=("$dir"/*.apk(N))
  if (( ! ${#apk} )); then
    mkdir -p "$dir"
    gh release download "$tag" -R "$REPO" -p '*.apk' -D "$dir" --clobber ||
      die "Release $tag has no APK to download."
    apk=("$dir"/*.apk(N))
  fi
  [[ -n "${apk[1]:-}" ]] || die "Release $tag has no APK."
  # The file installed is the release it claims to be.
  signed_by_release_key "${apk[1]}" || die "${apk[1]} is not signed with the release key."
  [[ "v$(version_of "${apk[1]}")" == "$tag" ]] ||
    die "${apk[1]} is version $(version_of "${apk[1]}"), not $tag. Delete $dir and run again."
  (( $(code_of "${apk[1]}") < CANDIDATE_CODE )) ||
    die "$tag has versionCode $(code_of "${apk[1]}"), not below the candidate's $CANDIDATE_CODE."
  PREVIOUS+=("${apk[1]}")
done

# --- on the device ---------------------------------------------------------

FAILED=0

# Opens the app and reports whether it is still running with no crash.
launch() {
  local label="$1" open_page="$2"
  adb logcat -b crash -c
  adb shell am start -n "$PKG/.MainActivity" >/dev/null 2>&1
  sleep 8
  if [[ "$open_page" == 1 ]]; then
    adb shell am start -a android.intent.action.VIEW -d https://example.com "$PKG" >/dev/null 2>&1
    sleep 5
  fi
  local log crash pid
  log="$(adb logcat -d -b crash)"
  # Only this app's crash: the line after its "Process: <package>, PID" names the exception.
  crash="$(print -r -- "$log" | sed -n "/AndroidRuntime: Process: $PKG, PID/{n;s/^.*AndroidRuntime: *//;p;}" | sed -n 1p)"
  pid="$(adb shell pidof "$PKG" | tr -d '\r')"
  adb shell am force-stop "$PKG"
  if [[ -n "$crash" || -z "$pid" ]]; then
    print -- "  ✗ $label: ${crash:-not running after launch}"
    return 1
  fi
  print -- "  ✓ $label starts"
}

fresh() {
  adb uninstall "$PKG" >/dev/null 2>&1 || true
  # Gone for certain, or a "fresh" install would be an update keeping its data.
  local left
  left="$(adb shell pm list packages "$PKG" | tr -d '\r')" || die "The device stopped answering."
  ! print -r -- "$left" | grep -x "package:$PKG" >/dev/null || die "$PKG is still installed after uninstalling."
  # Right after an uninstall the system can kill the next launch with the
  # removed task; a pause keeps that out of the result.
  sleep 5
}

install() {
  adb install -r "$1" >/dev/null || { print -- "  ✗ install of ${1:t} failed"; return 1 }
}

# Each step installs an APK and opens it; only the candidate's failure counts.
run_chain() {
  local title="$1"; shift
  print -- ""
  print -- "$title"
  fresh
  local first=1 apk
  for apk in "$@"; do
    install "$apk" || { FAILED=1; return }
    if [[ "$apk" == "$CANDIDATE" ]]; then
      launch "$CANDIDATE_VERSION (candidate)" "$first" || FAILED=1
    else
      launch "$(version_of "$apk")" "$first" || print -- "    (a shipped release; reported, not counted)"
    fi
    first=0
  done
}

print -- ""
print -- "Candidate $CANDIDATE_VERSION ($CANDIDATE_CODE) over: ${TAGS[*]}"

for apk in "${PREVIOUS[@]}"; do
  run_chain "$(version_of "$apk") → $CANDIDATE_VERSION" "$apk" "$CANDIDATE"
done
if (( ${#PREVIOUS} > 1 )); then
  run_chain "${TAGS[*]} → $CANDIDATE_VERSION, in order" "${PREVIOUS[@]}" "$CANDIDATE"
fi
run_chain "$CANDIDATE_VERSION, fresh install" "$CANDIDATE"

print -- ""
if (( FAILED )); then
  print -- "FAILED: do not upload this bundle."
  exit 1
fi
print -- "Passed. Still by hand: tabs, settings and widgets after the update (docs/release.md)."
