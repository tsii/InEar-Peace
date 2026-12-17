#!/usr/bin/env bash
# External acceptance driver for emulator-5570. Visible UI only; no app-private commands.
set -euo pipefail
ROOT=/home/dev/Klangraum-Legacy/klangraum-sued
EVID="$ROOT/acceptance/evidence"
ADB=(/home/dev/Android-Sdk/platform-tools/adb -s emulator-5570)
mkdir -p "$EVID"
log() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*" | tee -a "$EVID/driver.log"; }
shot() { local n="$1"; "${ADB[@]}" exec-out screencap -p > "$EVID/$n.png"; log "screenshot $n.png"; }
dump() { local n="$1"; "${ADB[@]}" shell uiautomator dump /sdcard/e-window.xml >/dev/null 2>&1 || true; "${ADB[@]}" exec-out cat /sdcard/e-window.xml > "$EVID/$n.xml"; log "uiautomator $n.xml"; }
xmltap() {
  # xmltap FILE PREDICATE [INDEX] : tap center of first matching node (or INDEX).
  local xy
  xy=$(python3 - "$EVID/$1.xml" "$2" "${3:-0}" <<'PY'
import sys, xml.etree.ElementTree as ET
path, pred, idx = sys.argv[1], sys.argv[2], int(sys.argv[3])
root = ET.parse(path).getroot()
def match(n):
    a=n.attrib
    if pred.startswith('text:'): return a.get('text','') == pred[5:]
    if pred.startswith('text~'): return pred[6:] in a.get('text','')
    if pred.startswith('desc:'): return a.get('content-desc','') == pred[5:]
    if pred.startswith('desc~'): return pred[6:] in a.get('content-desc','')
    if pred.startswith('id:'): return a.get('resource-id','').endswith(pred[3:])
    if pred.startswith('class:'): return a.get('class','') == pred[6:]
    return False
nodes=[n for n in root.iter('node') if match(n)]
if not nodes:
    print('NOT_FOUND', file=sys.stderr); sys.exit(2)
n=nodes[idx]
b=n.attrib['bounds']
import re
x1,y1,x2,y2=map(int,re.findall(r'\d+',b))
print((x1+x2)//2, (y1+y2)//2)
PY
  ); "${ADB[@]}" shell input tap $xy; log "tap $1 $2 ${3:-0} @ $xy"; sleep 1
}
tapxy() { "${ADB[@]}" shell input tap "$1" "$2"; log "tap xy $1 $2"; sleep 1; }
swipe() { "${ADB[@]}" shell input swipe "$1" "$2" "$3" "$4" "${5:-300}"; log "swipe $1 $2 -> $3 $4"; sleep 1; }
key() { "${ADB[@]}" shell input keyevent "$1"; log "key $1"; sleep 1; }
text() { "${ADB[@]}" shell input text "$1"; log "text $1"; sleep 1; }
unlock() { "${ADB[@]}" shell input keyevent KEYCODE_WAKEUP; "${ADB[@]}" shell wm dismiss-keyguard; "${ADB[@]}" shell svc power stayon true; }
case "${1:-}" in
  log) shift; log "$*" ;;
  shot) shift; shot "$1" ;;
  dump) shift; dump "$1" ;;
  tap) shift; xmltap "$1" "$2" "${3:-0}" ;;
  tapxy) shift; tapxy "$1" "$2" ;;
  swipe) shift; swipe "$1" "$2" "$3" "$4" "${5:-300}" ;;
  key) shift; key "$1" ;;
  unlock) unlock ;;
  night) "${ADB[@]}" shell cmd uimode night "$2"; log "night $2"; sleep 2 ;;
  font) "${ADB[@]}" shell settings put system font_scale "$2"; log "font_scale $2"; sleep 2 ;;
  density) "${ADB[@]}" shell wm density "$2"; log "density $2"; sleep 2 ;;
  *) echo "usage: $0 log|shot|dump|tap|tapxy|swipe|key|unlock|night|font|density ..." >&2; exit 2 ;;
esac