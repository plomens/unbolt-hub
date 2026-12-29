#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""Unbolt shared update checker — desktop apps (RootForge/Orbit/PolyQon/Hub).

Pure, Tk-free module. Apps call check() from their main loop (never from worker
threads — Python 3.14 + Tk will crash on cross-thread UI calls; poll a queue).

Usage:
    from updater import check
    result = check("orbit", "2.1.1", timeout=8)
    # -> {"update": bool, "latest": "2.1.2", "notes": "...", "url": "...", "error": None|str}

CLI (for scripts / curl-less testing):
    python3 updater.py orbit 2.1.1
"""
import json
import re
import sys
import urllib.request

MANIFEST = "https://getyahrootback.com/assets/versions.json"
UA = "UnboltUpdater/1.0"


def _ver_tuple(v):
    return [int(x) for x in re.findall(r"\d+", (v or "").split("-")[0])][:4]


def is_newer(latest, current):
    """True if latest > current, comparing dotted numeric versions."""
    a, b = _ver_tuple(latest), _ver_tuple(current)
    n = max(len(a), len(b))
    a += [0] * (n - len(a))
    b += [0] * (n - len(b))
    for x, y in zip(a, b):
        if x != y:
            return x > y
    return False


def fetch_manifest(timeout=8):
    """GET the manifest with a cache-busting query. Returns parsed dict or raises."""
    req = urllib.request.Request(
        "%s?v=%d" % (MANIFEST, __import__("time").time()),
        headers={"User-Agent": UA, "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def _check_manifest_signatures(m, t, platform_key):
    """Scaffold: fail closed if manifest/tool signature fields are present."""
    import os
    has_sig = False
    for v in (m.get("manifestSignature"), m.get("signature"), m.get("manifestSigKeyId"), m.get("sig_key_id"), m.get("sigKeyId")):
        if isinstance(v, str) and v.strip():
            has_sig = True
            break
    if platform_key:
        for k in (f"{platform_key}Signature", f"{platform_key}_signature", f"{platform_key}SigKeyId", f"{platform_key}_sig_key_id"):
            v = t.get(k)
            if isinstance(v, str) and v.strip():
                has_sig = True
                break
    if not has_sig:
        return None
    trusted = os.environ.get("UNBOLT_UPDATE_TRUSTED_KEYS") or os.environ.get("UNBOLT_UPDATE_TRUSTED_KEYS_JSON")
    if not trusted:
        for _p in (os.path.expanduser("~/.config/unbolt/signing/update-trusted-keys.json"), "/etc/unbolt/update-trusted-keys.json"):
            if os.path.exists(_p):
                trusted = _p
                break
    if not trusted:
        return "manifest/artifact signature fields present but no trusted update keys configured (fail closed; set UNBOLT_UPDATE_TRUSTED_KEYS[_JSON])"
    return "manifest/artifact signature verification not implemented in this updater build (fail closed; scaffold only - do not claim real signing)"


def check(tool, current_version, timeout=8):
    """One-shot update check for a tool. Never raises — errors in result['error']."""
    out = {"update": False, "latest": None, "notes": "", "url": None,
           "sha256": None, "error": None}
    try:
        m = fetch_manifest(timeout)
        t = m["tools"].get(tool, {})
        latest = t.get("desktopVersion") or t.get("version")
        if not latest:
            out["error"] = "tool '%s' not in manifest" % tool
            return out
        out["latest"] = latest
        out["notes"] = t.get("notes", "")
        out["update"] = is_newer(latest, current_version)
        if out["update"]:
            # prefer platform-specific artifact
            if sys.platform.startswith("win"):
                out["url"] = t.get("exe")
                out["sha256"] = t.get("exeSha256")
                plat = "exe"
            else:
                out["url"] = t.get("deb")
                out["sha256"] = t.get("debSha256")
                plat = "deb"
            if out["url"] and out["url"].startswith("/"):
                out["url"] = "https://getyahrootback.com" + out["url"]
            sha = str(out.get("sha256") or "").strip().lower()
            if out["url"] and not (str(out["url"]).startswith("https://www.getyahrootback.com/") or str(out["url"]).startswith("https://getyahrootback.com/")):
                out["update"] = False
                out["url"] = None
                out["error"] = "manifest URL not allowed"
            elif out["update"] and (len(sha) != 64 or any(c not in "0123456789abcdef" for c in sha)):
                out["update"] = False
                out["url"] = None
                out["error"] = "manifest missing or invalid SHA-256"
            else:
                sig_err = _check_manifest_signatures(m, t, plat)
                if sig_err:
                    out["update"] = False
                    out["url"] = None
                    out["error"] = sig_err
    except Exception as e:  # network / parse / schema
        out["error"] = str(e)[:200]
    return out


if __name__ == "__main__":
    if len(sys.argv) < 3:
        print("usage: updater.py <tool> <current-version>")
        sys.exit(2)
    print(json.dumps(check(sys.argv[1], sys.argv[2]), indent=2))
