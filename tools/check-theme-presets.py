#!/usr/bin/env python3
"""Check Hub APK presets against the shared PolyQon token table.

Reads the literal Colors rows in core/ThemePreset.java (the Android source of
truth) and compares them with shared/design_tokens.json. Read-only; exit 1 on
drift. The role mapping is the one used by the existing six presets:

  background=bg, surface=surface, surfaceVariant=surfaceAlt, outline=line,
  onSurface=text, onSurfaceVariant=dim, primary=primary, onPrimary=onPrimary,
  secondary=secondary, onSecondary=onPrimary
"""
from __future__ import annotations

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/com/unbolt/hub/core/ThemePreset.java"
TOKENS = pathlib.Path.home() / "polyqon-web/shared/design_tokens.json"
ROLES = ("bg", "surface", "surfaceAlt", "line", "text", "dim",
         "primary", "onPrimary", "secondary", "onPrimary")


def main() -> int:
    src = JAVA.read_text(encoding="utf-8")
    tokens = json.loads(TOKENS.read_text(encoding="utf-8"))
    problems = []
    found = 0
    for m in re.finditer(r'new ThemePreset\("([a-z]+)",\s*R\.string\.\w+,\s*(\d+),\s*'
                         r'new Colors\(([^)]*)\),\s*new Colors\(([^)]*)\)', src, re.S):
        pid, radius, dark_s, light_s = m.groups()
        found += 1
        preset = tokens["presets"].get(pid)
        if preset is None:
            problems.append(f"{pid}: missing from design_tokens.json")
            continue
        if int(radius) != preset["radius"]:
            problems.append(f"{pid}.radius: apk={radius} tokens={preset['radius']}")
        for mode, values in (("dark", dark_s), ("light", light_s)):
            got = [v.strip() for v in values.split(",")]
            if len(got) != len(ROLES):
                problems.append(f"{pid}.{mode}: {len(got)} roles, expected {len(ROLES)}")
                continue
            for role, value in zip(ROLES, got):
                want = "#" + value[-6:].upper()
                expect = preset[mode][role].upper()
                if want != expect:
                    problems.append(f"{pid}.{mode}.{role}: apk={want} tokens={expect}")
    # Resource colours: values/ = light, values-night/ = dark. Check the two
    # roles that map exactly to the token table (surfaceAlt -> surfaceVariant
    # and container, the mapping used by all six original presets).
    for mode, rel in (("light", "values"), ("dark", "values-night")):
        xml = (ROOT / f"app/src/main/res/{rel}/presets.xml").read_text(encoding="utf-8")
        for pid, preset in tokens["presets"].items():
            for role in ("surface_variant", "container"):
                m2 = re.search(rf'<color name="preset_{pid}_{role}">#([0-9A-Fa-f]{{6}})</color>', xml)
                if not m2:
                    problems.append(f"{rel}: missing preset_{pid}_{role}")
                    continue
                want, expect = m2.group(1).upper(), preset[mode]["surfaceAlt"].lstrip("#").upper()
                if want != expect:
                    problems.append(f"{rel}.{pid}.{role}: apk=#{want} tokens=#{expect}")

    print(f"Hub APK presets checked: {found} (tokens: {len(tokens['presets'])})")
    if found != len(tokens["presets"]):
        problems.append(f"preset count mismatch: apk={found} tokens={len(tokens['presets'])}")
    if problems:
        print("\n".join("  - " + p for p in problems[:40]))
        return 1
    print("all Hub APK preset colours and radii match the shared token table")
    return 0


if __name__ == "__main__":
    sys.exit(main())
