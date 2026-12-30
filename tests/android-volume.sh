#!/bin/sh
# Replayable regression check for FineVolume on a real device (Mi 9 Pro / Android 11 verified).
# Usage: sh tests/android-volume.sh [apk] [serial]
# Automated: install, enable a11y service, launch MainActivity, assert UI tree, check crash log.
# Volume keys: `adb input` injected events bypass AccessibilityService.onKeyEvent on MIUI,
# so VOL+/VOL- must be pressed physically; this script reports the speaker index before/after
# and the FVDBG log lines if present (debug builds). Expanded panel: tap Tune within 3.5s of a press.
set -u
APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
SERIAL=${2:-192.168.0.56:39095}
PKG=dev.finevolume.app
adb connect "$SERIAL" >/dev/null 2>&1
A="adb -s $SERIAL"
fail() { echo "FAIL: $1"; exit 1; }

echo "== install $APK"
$A install -r "$APK" 2>&1 | tail -1 | grep -q Success || fail install
$A shell settings put secure enabled_accessibility_services $PKG/$PKG.service.AccessibilityVolumeService
$A shell settings put secure accessibility_enabled 1

echo "== launch MainActivity"
$A logcat -c
$A shell am start -W -n $PKG/.MainActivity 2>&1 | grep -q "Status: ok" || fail launch
sleep 2
$A shell uiautomator dump /sdcard/w.xml >/dev/null 2>&1
XML=$($A exec-out cat /sdcard/w.xml)
for t in FineVolume "System Status" "Volume Resolution"; do
  echo "$XML" | grep -q "text=\"$t\"" || fail "missing UI text: $t"
done
echo "UI tree assertions passed"

spk() { $A shell dumpsys audio 2>/dev/null | grep -A6 '^- STREAM_MUSIC' | grep -o '2 (speaker): [0-9]*' | grep -o '[0-9]*'; }
echo "speaker index before physical presses: $(spk)"
echo "Now press VOL+ once, tap Tune (bottom icon of the panel), then VOL- once."
echo "Expanded panel stays 12s; this script polls for its window for 15s..."
for i in $(seq 1 15); do
  W=$($A shell dumpsys window windows 2>/dev/null | grep -c ACCESSIBILITY_OVERLAY)
  [ "$W" != "0" ] && break
  sleep 1
done
echo "accessibility-overlay windows seen: ${W:-0}"
echo "speaker index after: $(spk)"
$A shell dumpsys window windows 2>/dev/null | grep -E "^  Window #" | grep -i finevolume | head -3
echo "== crash check"
$A logcat -d 2>/dev/null | grep -E "FATAL EXCEPTION|AndroidRuntime.*$PKG" | head -5
$A shell pidof $PKG >/dev/null || fail "process died"
echo "== FVDBG (physical-press evidence, debug builds only)"
$A logcat -d 2>/dev/null | grep FVDBG | head -10
echo PASS
