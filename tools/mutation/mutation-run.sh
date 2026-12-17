#!/usr/bin/env bash
# Mutation acceptance runner for Klangraum Süd (client brief §7 "Prüfung von außen" / M1–M6).
# Sequence: original control run -> six individually mutated runs -> original again.
# A mutation counts as DETECTED only via a reproducible subject-specific JUnit assertion
# failure in the mutated run with green control runs. Crashes, missing methods, timeouts
# or non-started variants remain OPEN and must be reported as such.
#
# Usage: ANDROID_SERIAL=emulator-5570 bash tools/mutation/mutation-run.sh
# Results: tools/mutation/results/<ts>/{original,m1..m6,original-final}/ + summary.txt

set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1

EMU="${ANDROID_SERIAL:-emulator-5570}"
SRC=app/src/main/kotlin/de/klangraum/sued/app/AppViewModel.kt
OUT=tools/mutation/results/$(date -u +%Y%m17T%H%M%SZ)
mkdir -p "$OUT"
echo "mutation run start $(date -u +%Y-%m-%dT%H:%M:%SZ) emulator=$EMU out=$OUT" | tee -a "$OUT/summary.txt"

run_suite() {
  local label="$1"
  local dir="$OUT/$label"
  mkdir -p "$dir"
  echo "=== [$label] $(date -u +%H:%M:%SZ) ===" | tee -a "$OUT/summary.txt"
  if ANDROID_SERIAL=$EMU ./gradlew :app:connectedDebugAndroidTest >"$dir/gradle.log" 2>&1; then
    rc=0
  else
    rc=1
  fi
  cp app/build/outputs/androidTest-results/connected/debug/*.xml "$dir/" 2>/dev/null
  # Per-test verdicts from the XML
  for f in "$dir"/TEST-*.xml; do
    [ -f "$f" ] || continue
    python3 - "$f" <<'PY'
import sys, xml.etree.ElementTree as ET
t = ET.parse(sys.argv[1]); r = t.getroot()
for tc in r.iter('testcase'):
    fails = [f.get('message','') for f in tc.iter('failure')]
    errs  = [e.get('message','') for e in tc.iter('error')]
    status = 'PASS' if not fails and not errs else ('CRASH' if errs else 'FAIL')
    if status != 'PASS':
        print(f"  {status} {tc.get('classname','?').split('.')[-1]}.{tc.get('name','?')}: {(fails or errs or [''])[0][:160]}")
PY
  done >> "$OUT/summary.txt" 2>&1
  echo "  gradle rc=$rc (rc!=0 means failures/crashes present)" | tee -a "$OUT/summary.txt"
}

apply_mutation() {
  local id="$1" line_no="$2" insert="$3"
  cp "$SRC" "$SRC.mutbak"
  # insert after the function's opening line
  sed -i "${line_no}a\\        ${insert}" "$SRC"
  echo "applied $id: after line $line_no: ${insert}"
}

restore_src() {
  if [ -f "$SRC.mutbak" ]; then mv "$SRC.mutbak" "$SRC"; fi
}

trap 'restore_src' EXIT

# --- original control run
run_suite original

# --- the six client-mandated mutations (exact semantics, minimal diff)
declare -A MUT
# M1: setLevel returns early at level == 6 (expected detection: U02)
MUT[m1]="417:if (level == 6) return  // MUTATION M1"
# M2: switchOff returns immediately (expected: U08 and U11)
MUT[m2]="429:return  // MUTATION M2"
# M3: onDeviceSessionStarted skips processing (expected: U13)
MUT[m3]="434:return  // MUTATION M3"
# M4: onLauncherOpen skips the launcher reset (expected: U06)
MUT[m4]="440:return  // MUTATION M4"
# M5: applySpeech ignores the selection (expected: U04)
MUT[m5]="446:return  // MUTATION M5"
# M6: retryRestore ignores the manual retry (expected: U17)
MUT[m6]="452:return  // MUTATION M6"

for id in m1 m2 m3 m4 m5 m6; do
  IFS=':' read -r line insert <<< "${MUT[$id]}"
  apply_mutation "$id" "$line" "$insert"
  if ! git diff --quiet -- "$SRC" 2>/dev/null; then :; fi
  run_suite "$id"
  restore_src
done

# --- original again (final control)
run_suite original-final

echo "mutation run end $(date -u +%Y-%m-%dT%H:%M:%SZ)" | tee -a "$OUT/summary.txt"
echo "IMPORTANT: verify $SRC is restored (git status) and rebuild before packaging."
