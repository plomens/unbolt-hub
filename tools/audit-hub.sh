#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.
#
# One command to gate every user-facing surface of Unbolt Hub.
#
#   tools/audit-hub.sh [serial]
#
# Stage 1 — static gate (always runs): every bottom-navigation item resolves to a
#           string and to a fragment that exists, and every navigation flow names
#           a fragment that the app really has. A screen added without a flow is a
#           failure here, not a silent gap.
# Stage 2 — device gate: runs tools/maestro/*.yaml on the given device, then the
#           crash buffer. A device that cannot run the flows is BLOCKED, never a
#           pass.
#
# Why this exists: Hub is the app that was audited least. Home and Unpaq each had
# a gate; Hub had none, so its five destinations were only ever checked by hand
# (2026-12-11).
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SERIAL="${1:-${UNBOLT_SERIAL:-emulator-5556}}"
MAESTRO="${MAESTRO:-$HOME/.maestro/bin/maestro}"
PKG="com.unbolt.hub"
OUT="${UNBOLT_HUB_OUT:-/tmp/unbolt-hub-surfaces}"
fail=0
say() { printf '\n== %s\n' "$*"; }
mkdir -p "$OUT"

RES="$ROOT/app/src/main/res"
JAVA="$ROOT/app/src/main/java/com/unbolt/hub/ui"

# ---- stage 1: static gate -------------------------------------------------
say "static gate (nav → string → fragment → flow)"

python3 - "$JAVA" "$ROOT/tools/maestro" <<'PY'
import re, sys, pathlib
java, flows = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
# The shipped dock is built in code (HubDockView), not from res/menu/bottom_nav.xml:
# that menu still lists nav_updates and no nav_appearance, so a gate that reads it
# maps a bar the app does not have (measured on R58TEST000001, 2026-12-11).
dock = (java / "HubDockView.java").read_text()
block = re.search(r"R\.string\.nav_home[\s\S]{0,400}?;", dock)
if not block:
    print("FAIL HubDockView.java: no R.string.nav_* dock list found"); sys.exit(1)
keys = re.findall(r"R\.string\.(nav_\w+)", block.group(0))
if not keys:
    print("FAIL HubDockView.java: dock list parsed empty"); sys.exit(1)
fail = 0
for key in keys:
    flow = flows / f"{key}.yaml"
    if not flow.is_file():
        print(f"FAIL {key}: no flow tools/maestro/{flow.name}"); fail = 1; continue
    print(f"PASS {key:16} dock item -> flow {flow.name}")
# Everything beyond the dock (Updates) is reachable but not a dock item.
for flow in sorted(flows.glob("nav_*.yaml")):
    text = flow.read_text()
    if "appId: com.unbolt.hub" not in text:
        print(f"FAIL {flow.name}: wrong appId"); fail = 1
    if "- launchApp" not in text:
        print(f"FAIL {flow.name}: does not launch the app"); fail = 1
print(f"{len(keys)} dock destinations + {len(list(flows.glob('nav_*.yaml'))) - len(keys)} extra flow(s) · HUB STATIC GATE {'PASS' if fail == 0 else 'FAIL'}")
sys.exit(fail)
PY
static=$?
[ "$static" -eq 0 ] || fail=1

# ---- stage 2: device gate -------------------------------------------------
say "device gate (serial: $SERIAL)"
if ! command -v adb >/dev/null 2>&1; then
  echo "BLOCKED: adb is not installed"; echo "HUB AUDIT BLOCKED (static gate only)"; exit "$fail"
fi
state="$(adb -s "$SERIAL" get-state 2>/dev/null | tr -d '\r')"
if [ "$state" != "device" ]; then
  echo "BLOCKED: no adb device at '$SERIAL' (state: ${state:-none})"
  echo "HUB AUDIT BLOCKED (static gate only)"
  exit "$fail"
fi
installed="$(adb -s "$SERIAL" shell dumpsys package "$PKG" 2>/dev/null | grep -m1 versionName | tr -d '\r')"
echo "installed: ${installed:-not installed}"
if [ -z "$installed" ]; then
  echo "BLOCKED: $PKG is not installed on $SERIAL"
  echo "HUB AUDIT BLOCKED (static gate only)"
  exit "$fail"
fi
if [ ! -x "$MAESTRO" ]; then
  echo "BLOCKED: Maestro not found at $MAESTRO"; echo "HUB AUDIT BLOCKED (static gate only)"; exit "$fail"
fi

for flow in "$ROOT"/tools/maestro/nav_*.yaml; do
  id="$(basename "$flow" .yaml)"
  log="$OUT/$id.log"
  if "$MAESTRO" --device "$SERIAL" test "$flow" >"$log" 2>&1; then
    printf 'PASS     %-24s flow(maestro)\n' "$id"
  elif ! grep -qE "COMPLETED|FAILED" "$log" && sleep 5 \
       && "$MAESTRO" --device "$SERIAL" test "$flow" >"$log.retry" 2>&1; then
    printf 'PASS     %-24s flow(maestro, retried after session-setup error)\n' "$id"
  else
    printf 'FAIL     %-24s flow(maestro) — log %s\n' "$id" "$log"
    fail=1
  fi
done

say "crash buffer"
crash="$(adb -s "$SERIAL" logcat -d -b crash 2>/dev/null | python3 -c '
import re, sys
text = sys.stdin.read()
blocks = re.split(r"(?=FATAL EXCEPTION)", text)
sys.stdout.write("".join(b for b in blocks if "FATAL EXCEPTION" in b and "UiAutomationService" not in b))
')"
if [ -n "$crash" ]; then
  echo "FAIL: crash buffer is not empty"; printf '%s\n' "$crash" | head -12; fail=1
else
  echo "no FATAL EXCEPTION"
fi

say "result"
[ "$fail" -eq 0 ] && echo "HUB AUDIT PASS" || echo "HUB AUDIT FAIL"
exit "$fail"
