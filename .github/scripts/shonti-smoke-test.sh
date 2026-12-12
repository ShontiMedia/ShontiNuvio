#!/usr/bin/env bash
# Start-up smoke test run by shonti-build.yml (kept in .github/scripts: scripts/ is gitignored) before anything is published.
# Installs the arm64 APK on an x86_64 emulator (ARM translation), opens the app and fails if it
# crashes or is not running after the wait. Owner rule 2026-12-05: no release without this passing.
set -u
APK="$1"; PKG="${2:-com.shontinuvio.app}"; WAIT="${3:-45}"; TAG="${4:-app}"
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'
adb logcat -c
echo "Installing $APK"
if ! adb install -r -g "$APK"; then echo "::error::install failed"; exit 1; fi
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep "$WAIT"
adb logcat -d > smoke-$TAG-logcat.txt
pid=$(adb shell pidof "$PKG" | tr -d '\r')
crash=$(grep -n -A40 "FATAL EXCEPTION" smoke-$TAG-logcat.txt | grep -B2 -A40 "Process: $PKG" | head -80)
native=$(grep -n -A20 ">>> $PKG <<<" smoke-$TAG-logcat.txt | head -40)
# Caught errors that mean the shrinker broke a call (build 185: Live TV caught NoSuchMethodError and hung).
apppid=$(adb shell pidof "$PKG" | tr -d '\r')
linkerr=$(grep -E "NoSuchMethodError|NoSuchFieldError|NoClassDefFoundError|AbstractMethodError|IncompatibleClassChangeError|VerifyError" smoke-$TAG-logcat.txt | grep -E "\( *${apppid:-NOPID}\)|[ ]${apppid:-NOPID}[ ]" | head -20)
if [ -n "$crash" ] || [ -n "$native" ] || [ -n "$linkerr" ] || [ -z "$pid" ]; then
  echo "::error::App did not stay open (pid='${pid}'). Release blocked."
  [ -n "$crash" ] && echo "$crash"
  [ -n "$native" ] && echo "$native"
  [ -n "$linkerr" ] && echo "$linkerr"
  grep -E "AndroidRuntime|ActivityManager.*$PKG|DEBUG  " smoke-$TAG-logcat.txt | tail -60
  exit 1
fi
adb shell screencap -p /sdcard/smoke.png && adb pull /sdcard/smoke.png smoke-$TAG.png >/dev/null
echo "App is running after ${WAIT}s (pid $pid). Smoke test passed ($TAG)."
