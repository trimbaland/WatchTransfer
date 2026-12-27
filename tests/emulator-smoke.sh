#!/usr/bin/env bash
set -euo pipefail
mkdir -p emulator-evidence
adb wait-for-device
adb install -r WatchTransfer-v0.3.0-debug.apk
adb install -r WatchTransfer-instrumentation.apk
adb shell am instrument -w -r com.watchtransfer.app.test/androidx.test.runner.AndroidJUnitRunner | tee emulator-evidence/instrumentation.txt
grep -F 'OK (21 tests)' emulator-evidence/instrumentation.txt
adb shell pm clear com.watchtransfer.app >/dev/null
adb shell am start -W -n com.watchtransfer.app/.MainActivity
sleep 2
capture() {
  adb shell uiautomator dump /sdcard/wt-ui.xml >/dev/null
  adb pull /sdcard/wt-ui.xml "emulator-evidence/$1.xml" >/dev/null
  adb exec-out screencap -p > "emulator-evidence/$1.png"
}
assert_text(){
  python3 - "$1" "$2" <<'PY'
import sys,xml.etree.ElementTree as ET
r=ET.parse(sys.argv[1]); assert any((n.get("text") or "").casefold()==sys.argv[2].casefold() for n in r.iter("node")),sys.argv[2]
PY
}
tap_text(){
  local xy
  xy="$(python3 - "$1" "$2" <<'PY'
import sys,re,xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).iter("node"):
    if (n.get("text") or "").casefold()==sys.argv[2].casefold():
        a,b,c,d=map(int,re.findall(r"\d+",n.get("bounds")))
        print((a+c)//2,(b+d)//2)
        break
else: raise SystemExit("Missing control: "+sys.argv[2])
PY
)"
  adb shell input tap $xy
  sleep 1
}
# If the emulator's unrelated system launcher freezes (seen in v0.2),
# retain evidence and dismiss that specific system dialog only. Never suppress
# WatchTransfer ANRs, crashes or a missing app control.
dump() {
  capture "$1"
  if python3 - "$1" <<'PYQA'
import sys,xml.etree.ElementTree as ET
nodes=list(ET.parse("emulator-evidence/"+sys.argv[1]+".xml").iter("node"))
sys.exit(0 if any(n.get("package")=="android" and n.get("text")=="Pixel Launcher isn't responding" for n in nodes) else 1)
PYQA
  then
    echo "Emulator Pixel Launcher ANR; retaining system dialog evidence"
    cp "emulator-evidence/$1.png" "emulator-evidence/$1-launcher-anr.png"
    cp "emulator-evidence/$1.xml" "emulator-evidence/$1-launcher-anr.xml"
    tap_text "emulator-evidence/$1.xml" "Close app"
    capture "$1"
  fi
}
dump home
assert_text emulator-evidence/home.xml "Pair my watch"
assert_text emulator-evidence/home.xml "One-time setup required."
tap_text emulator-evidence/home.xml "Pair my watch"
dump pairing
assert_text emulator-evidence/pairing.xml "Pair your Galaxy Watch"
# A genuine Android dialog, no discovery fixture, so the manual fallback should remain usable.
assert_text emulator-evidence/pairing.xml "Enter address manually"
tap_text emulator-evidence/pairing.xml "Pair"
dump empty-code
# Error remains in pairing dialogue; no network call.
assert_text emulator-evidence/empty-code.xml "Pair your Galaxy Watch"
tap_text emulator-evidence/empty-code.xml "Cancel"
adb shell settings put system font_scale 1.3
adb shell am force-stop com.watchtransfer.app
adb shell am start -W -n com.watchtransfer.app/.MainActivity
sleep 2
dump large-text
assert_text emulator-evidence/large-text.xml "Pair my watch"
adb shell settings put system font_scale 1.0
adb shell am force-stop com.watchtransfer.app
adb shell am start -W -n com.watchtransfer.app/.MainActivity
sleep 1
dump reopen
assert_text emulator-evidence/reopen.xml "Pair my watch"
echo "Real Android smoke: launch, pairing dialog, blank-code validation, 130% font, relaunch passed"
