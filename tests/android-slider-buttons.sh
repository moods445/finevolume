#!/bin/sh
# E2E cases for FineVolume defaults (45) and slider +/- buttons, on device 56 (Mi 9 Pro).
# Usage: sh tests/android-slider-buttons.sh [apk] [serial]
# Case 1: fresh install default volume resolution == 45 (MainActivity UI tree).
# Case 2: collapsed overlay exposes Decrease/Increase volume buttons (vertical slider).
# Case 3: expanded panel exposes -/+ on every system slider (Media/Call/Ring/Notification/Alarm).
# Case 4: + tap raises STREAM_MUSIC speaker index a little; - tap lowers it back.
# Physical keys cannot be injected (MIUI bypasses the a11y key filter), so during the poll
# window a human must HOLD VOL+ until the expanded panel appears, then release it.
set -u
APK=${1:-app/build/outputs/apk/release/app-release.apk}
SERIAL=${2:-192.168.0.56:39095}
PKG=dev.finevolume.app
adb connect "$SERIAL" >/dev/null 2>&1
A="adb -s $SERIAL"
fail() { echo "FAIL: $1"; exit 1; }
pass() { echo "PASS: $1"; }

dump_ui() {
  timeout 40 $A shell uiautomator dump /sdcard/w.xml >/dev/null 2>&1
  timeout 20 $A exec-out cat /sdcard/w.xml > /tmp/fv-ui.xml 2>/dev/null || true
}
center_of() {
  python3 -c "import re; x=open('/tmp/fv-ui.xml').read(); m=re.search(r'content-desc=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', x); print(f'{(int(m[1])+int(m[3]))//2} {(int(m[2])+int(m[4]))//2}' if m else '')"
}
count_desc() { grep -o "content-desc=\"$1\"" /tmp/fv-ui.xml 2>/dev/null | wc -l | tr -d ' '; }
spk() { timeout 20 $A shell dumpsys audio 2>/dev/null | grep -A6 '^- STREAM_MUSIC' | grep -o '2 (speaker): [0-9]*' | grep -o '[0-9]*$'; }
tap_desc() {
  C=$(center_of "$1"); [ -n "$C" ] || fail "no bounds for content-desc: $1"
  echo "tap $1 at $C"; timeout 15 $A shell input tap $C
}

echo "== setup: install, fresh data (default resolution), enable a11y"
timeout 120 $A install -r "$APK" 2>&1 | tail -1 | grep -q Success || fail install
timeout 30 $A shell pm clear $PKG >/dev/null 2>&1
timeout 20 $A shell settings put secure enabled_accessibility_services $PKG/$PKG.service.AccessibilityVolumeService
timeout 20 $A shell settings put secure accessibility_enabled 1
# MIUI resets accessibility authorization asynchronously after pm clear; re-put until bound.
BOUND=0
I=0
while [ $I -lt 6 ]; do
  sleep 2
  timeout 20 $A shell dumpsys accessibility 2>/dev/null | grep -q "label=FineVolume" && { BOUND=1; break; }
  timeout 20 $A shell settings put secure enabled_accessibility_services $PKG/$PKG.service.AccessibilityVolumeService
  I=$((I+1))
done
[ "$BOUND" = 1 ] || fail "accessibility service not bound after re-enable retries (enable it manually in Settings)"
timeout 20 $A logcat -c

echo "== Case 1: default resolution is 45"
timeout 30 $A shell am start -W -n $PKG/.MainActivity >/dev/null 2>&1
sleep 2; dump_ui
grep -q 'text="Volume Resolution"' /tmp/fv-ui.xml || fail "resolution card missing"
grep -q 'text="45"' /tmp/fv-ui.xml || fail "default resolution is not 45"
pass "default resolution == 45"

IDX0=$(spk); echo "speaker index before: $IDX0"
echo "ACTION NEEDED: HOLD VOL+ now until the expanded panel opens, then release. Polling 120s..."

echo "== Case 2: collapsed overlay + Expand tap"
FOUND=0
I=0
while [ $I -lt 30 ]; do
  dump_ui
  if grep -q 'content-desc="Expand Volume"' /tmp/fv-ui.xml; then FOUND=1; break; fi
  I=$((I+1)); sleep 2
done
[ "$FOUND" = 1 ] || fail "collapsed overlay never appeared (was VOL+ held?)"
DC=$(count_desc "Decrease volume"); IC=$(count_desc "Increase volume")
echo "collapsed buttons: decrease=$DC increase=$IC"
[ "$DC" -ge 1 ] && [ "$IC" -ge 1 ] || fail "vertical slider +/- buttons missing"
pass "collapsed vertical slider has -/+"

tap_desc "Expand Volume"

echo "== Case 3: expanded panel buttons on all system sliders"
FOUND=0; I=0
while [ $I -lt 10 ]; do
  dump_ui
  if grep -q 'text="SYSTEM VOLUME"' /tmp/fv-ui.xml; then FOUND=1; break; fi
  sleep 1; I=$((I+1))
done
[ "$FOUND" = 1 ] || fail "expanded panel never appeared"
DC=$(count_desc "Decrease volume"); IC=$(count_desc "Increase volume")
echo "expanded buttons: decrease=$DC increase=$IC"
[ "$DC" -ge 5 ] && [ "$IC" -ge 5 ] || fail "expanded +/- buttons incomplete (need >=5 each)"
pass "expanded panel has -/+ on all system sliders"

echo "== Case 4: +/- taps move volume by one 1/45 step"
IDX0=$(spk); echo "index before taps: $IDX0"
tap_desc "Increase volume"; sleep 1
IDX1=$(spk); echo "index after + tap: $IDX1"
D1=$((IDX1 - IDX0)); [ "$D1" -ge 1 ] && [ "$D1" -le 8 ] || fail "+ tap delta out of range: $D1 (expected ~3-4 at res 45 / max 150)"
pass "+ tap raised index by $D1"
tap_desc "Decrease volume"; sleep 1
IDX2=$(spk); echo "index after - tap: $IDX2"
[ "$IDX2" -lt "$IDX1" ] || fail "- tap did not lower index"
pass "- tap lowered index to $IDX2"

timeout 20 $A shell pidof $PKG >/dev/null || fail "process died"
timeout 30 $A logcat -d 2>/dev/null | grep -q "FATAL EXCEPTION" && fail "crash in logcat" || true
echo "ALL PASS"
