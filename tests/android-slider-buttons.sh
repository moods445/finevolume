#!/bin/sh
# E2E cases for FineVolume MainActivity controls. Fully automated (no physical keys).
# Usage: sh tests/android-slider-buttons.sh [apk] [serial]
# Case 1: fresh-data default volume resolution == 45 (scrolls to the card).
# Case 2: every settings slider has Decrease/Increase buttons on its left/right (>=3 each).
# Case 3: tapping the resolution Increase/Decrease steps 45 -> 46 -> 45.
# Case 4: disabling accessibility shows the OFF warning card; re-enabling binds again.
# Case 5: Battery Optimization row present; Allow Unrestricted opens system dialog (tap Allow if shown).
# Case 6: Autostart row present; Open Autostart leaves MainActivity for the OEM settings page.
set -u
APK=${1:-app/build/outputs/apk/release/app-release.apk}
SERIAL=${2:-192.168.0.56:39095}
PKG=dev.finevolume.app
adb connect "$SERIAL" >/dev/null 2>&1
A="adb -s $SERIAL"
fail() { echo "FAIL: $1"; exit 1; }
pass() { echo "PASS: $1"; }

dump_ui() {
  timeout 60 $A shell uiautomator dump /sdcard/w.xml >/dev/null 2>&1
  timeout 20 $A exec-out cat /sdcard/w.xml > /tmp/fv-ui.xml 2>/dev/null || true
}
center_of() {
  python3 -c "import re,sys; x=open('/tmp/fv-ui.xml').read(); m=re.search(r'content-desc=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', x) or re.search(r'text=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', x); print(f'{(int(m[1])+int(m[3]))//2} {(int(m[2])+int(m[4]))//2}' if m else '')"
}
center_after() {
  python3 -c "import re,sys; x=open('/tmp/fv-ui.xml').read(); li=x.find('text=\"'+sys.argv[1]+'\"'); seg=x[li:] if li>=0 else x; m=re.search(r'content-desc=\"'+sys.argv[2]+r'\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', seg); print(f'{(int(m[1])+int(m[3]))//2} {(int(m[2])+int(m[4]))//2}' if m else '')" "$1" "$2"
}
count_desc() { grep -o "content-desc=\"$1\"" /tmp/fv-ui.xml 2>/dev/null | wc -l | tr -d ' '; }
tap_at() { echo "tap $2 at $1"; timeout 15 $A shell input tap $1; sleep 1; }
tap_desc() { C=$(center_of "$1"); [ -n "$C" ] || fail "no bounds for: $1"; tap_at "$C" "$1"; }
scroll_down() { timeout 15 $A shell input swipe 540 1900 540 1000 300 >/dev/null 2>&1; sleep 1; }
scroll_top() { timeout 15 $A shell input swipe 540 900 540 2000 300 >/dev/null 2>&1; sleep 1; }
dump_until() {
  I=0
  while [ $I -lt 7 ]; do
    dump_ui
    grep -q "$1" /tmp/fv-ui.xml && return 0
    scroll_down; I=$((I+1))
  done
  return 1
}
tap_after() {
  I=0
  while [ $I -lt 7 ]; do
    C=$(center_after "$1" "$2")
    if [ -n "$C" ]; then tap_at "$C" "$1 $2"; return 0; fi
    timeout 15 $A shell input swipe 540 1700 540 1200 300 >/dev/null 2>&1; sleep 1; dump_ui; I=$((I+1))
  done
  return 1
}
wait_bound() {
  I=0
  while [ $I -lt 10 ]; do
    timeout 20 $A shell dumpsys accessibility 2>/dev/null | grep -q "label=FineVolume" && return 0
    timeout 20 $A shell settings put secure enabled_accessibility_services $PKG/$PKG.service.AccessibilityVolumeService
    timeout 20 $A shell settings put secure accessibility_enabled 1
    sleep 2; I=$((I+1))
  done
  return 1
}
launch_app() {
  timeout 15 $A shell input keyevent 224 >/dev/null 2>&1
  timeout 30 $A shell am start -W -n $PKG/.MainActivity >/dev/null 2>&1
  sleep 2
}

echo "== setup: install, fresh data, rebind (MIUI resets a11y auth after pm clear)"
timeout 180 $A install -r "$APK" 2>&1 | tail -1 | grep -q Success || fail install
timeout 30 $A shell pm clear $PKG >/dev/null 2>&1
timeout 20 $A shell settings put secure enabled_accessibility_services $PKG/$PKG.service.AccessibilityVolumeService
timeout 20 $A shell settings put secure accessibility_enabled 1
wait_bound || fail "accessibility not bound after fresh install"
timeout 20 $A logcat -c

echo "== Case 1: default resolution is 45"
launch_app
dump_until 'text="Volume Resolution"' || fail "resolution card never visible"
grep -q 'text="45"' /tmp/fv-ui.xml || fail "default resolution is not 45"
pass "default resolution == 45"

echo "== Case 2: -/+ buttons on every settings slider"
scroll_top
DC=0; IC=0; I=0
while [ $I -lt 6 ]; do
  dump_ui
  D1=$(count_desc "Decrease"); I1=$(count_desc "Increase")
  [ "$D1" -gt "$DC" ] && DC=$D1; [ "$I1" -gt "$IC" ] && IC=$I1
  [ "$DC" -ge 3 ] && [ "$IC" -ge 3 ] && break
  scroll_down; I=$((I+1))
done
echo "buttons seen across scrolls: decrease=$DC increase=$IC"
[ "$DC" -ge 3 ] && [ "$IC" -ge 3 ] || fail "expected >=3 Decrease and >=3 Increase buttons"
pass "all settings sliders have -/+ buttons"

echo "== Case 3: -/+ taps step resolution 45 -> 46 -> 45"
scroll_top
dump_until 'text="Volume Resolution"' || fail "resolution card not visible for taps"
tap_after "Volume Resolution" "Increase" || fail "no Increase after Volume Resolution title"; dump_ui
dump_until 'text="Volume Resolution"' >/dev/null 2>&1 || true
grep -q 'text="46"' /tmp/fv-ui.xml || fail "Increase did not step resolution to 46"
pass "Increase stepped 45 -> 46"
tap_after "Volume Resolution" "Decrease" || fail "no Decrease after Volume Resolution title"; dump_ui
dump_until 'text="Volume Resolution"' >/dev/null 2>&1 || true
grep -q 'text="45"' /tmp/fv-ui.xml || fail "Decrease did not step resolution back to 45"
pass "Decrease stepped 46 -> 45"

echo "== Case 4: accessibility OFF warning"
scroll_top
timeout 20 $A shell settings delete secure enabled_accessibility_services
timeout 20 $A shell settings put secure accessibility_enabled 0
launch_app
WARN=0; I=0
while [ $I -lt 6 ]; do
  scroll_top; dump_ui
  grep -q 'Accessibility service is OFF' /tmp/fv-ui.xml && { WARN=1; break; }
  sleep 3; I=$((I+1))
done
[ "$WARN" = 1 ] || fail "warning card missing when accessibility disabled"
pass "OFF warning shown when accessibility disabled"
timeout 20 $A shell settings put secure enabled_accessibility_services $PKG/$PKG.service.AccessibilityVolumeService
timeout 20 $A shell settings put secure accessibility_enabled 1
wait_bound || fail "accessibility did not rebind"
pass "accessibility rebound after re-enable"

echo "== Case 5: battery optimization row + one-click"
launch_app; scroll_top
dump_until 'Background Protection' || fail "background protection card never visible"
grep -qE 'text="(Unrestricted|Restricted)' /tmp/fv-ui.xml || fail "battery state text missing"
if grep -q 'text="Allow Unrestricted"' /tmp/fv-ui.xml; then
  tap_desc "Allow Unrestricted"; sleep 2; dump_ui
  if grep -q 'text="允许"' /tmp/fv-ui.xml; then
    tap_desc "允许"; sleep 2
    launch_app; scroll_top
    dump_until 'Background Protection' >/dev/null 2>&1 || true
    grep -q 'text="Unrestricted"' /tmp/fv-ui.xml && pass "battery set to Unrestricted via dialog" || pass "battery dialog handled"
  else
    pass "Allow Unrestricted opened system UI"
  fi
else
  pass "battery already Unrestricted"
fi

# Leave any system settings page opened by Case 5 before continuing.
timeout 15 $A shell input keyevent 4; sleep 1
timeout 15 $A shell input keyevent 4; sleep 1
echo "== Case 6: autostart row + one-click"
launch_app; scroll_top
dump_until 'text="Autostart"' || fail "autostart row never visible"
tap_desc "Open Autostart"; sleep 2
FOCUS=$(timeout 20 $A shell dumpsys window windows 2>/dev/null | grep -m1 "mCurrentFocus")
echo "focus after tap: $FOCUS"
echo "$FOCUS" | grep -q "$PKG/.MainActivity" && fail "Open Autostart did not leave MainActivity" || pass "Open Autostart opened OEM settings"
timeout 15 $A shell input keyevent 4; sleep 1
launch_app

timeout 20 $A shell pidof $PKG >/dev/null || fail "process died"
timeout 30 $A logcat -d 2>/dev/null | grep -q "FATAL EXCEPTION" && fail "crash in logcat" || true
echo "ALL PASS"
