# Unbolt Hub desktop

GPL-3.0-or-later. The desktop control panel for the Unbolt family: launches
RootForge, Orbit and PolyQon, links to the device wiki and methods, listens for
the Hub phone app's read-only LAN broadcast, and checks `versions.json` for tool
updates.

Version `0.8.0` (`desktop/VERSION` and `VERSION` in `hub.py`); the Android Hub app is
versioned separately.

## Vol.4 visual shell

The desktop uses the same visual language as the Vol.4 Android apps:

- Floating 24 px top bar with the `Unbolt` + accent-gradient `Hub` wordmark,
  help, search/palette and refresh actions.
- Floating 24 px five-cell dock (Home, Tools, Updates, Advanced, About) with
  6 px inner padding, 54 px row, 2 px cell gaps, 21 px line icons and a
  sliding 16 px-radius selected pill. Each tab has its own accent:
  blue → purple → cyan → green → gold.
- Static three-colour Manager aurora (green top-right, blue bottom-left,
  purple centre), generated once into a cached image per size/theme. It is
  never redrawn per frame.
- 24 px cards with 18 px padding, section dots/uppercase labels, one-pass
  diagonal accent sheen on page entry, hover lift/edge, pressed compression
  and 2 px accent keyboard rings.
- Canvas-drawn surfaces keep the geometry honest in Tk: `RoundedSurface`
  24 px panels with embedded `create_window` content, `PillButton` 16 px
  buttons (44 px target), and 14 px status chips.
- Light, Dark and System are equal themes. **Advanced → Appearance** has the
  theme, reduced-motion and display-scale controls; the choice is remembered
  in `~/.config/unbolt/unbolt-hub.json`.
- Reduced motion skips the page fade, the sheen and the dock slide. It still
  follows the desktop animation setting and `UNBOLT_REDUCED_MOTION=1`.

## Navigation map

Five destinations, always visible in the floating dock:

| Destination | What lives there |
|---|---|
| **Home** | Phone status, one primary **Find my phone** action, pairing PIN/QR (collapsed), and shortcuts to Tools and Updates. |
| **Tools** | One card per launcher (RootForge, Orbit, PolyQon) with install/update state, plus **Mirror and test labs** and **Learn** accordions. |
| **Updates** | One primary desktop update action, **Tool versions**, and **Phone apps (APK)** with read-only package state and guarded **Push update**. |
| **Advanced** | Read-only **Device scan (adb)**, **Device vitals**, **Network and pairing**, **Troubleshooting and logs**, **Tutorial and preferences**, and the **Glossary**. |
| **About** | Website, downloads, device wiki, rooting methods, license, support and build details. |

Every tool, link, scan, the update banner and the status line is reachable. Long
groups are collapsible with a one-line summary, and each accordion remembers its
open or closed state in `~/.config/unbolt/unbolt-hub.json` (or
`$XDG_CONFIG_HOME/unbolt/unbolt-hub.json`).

## First run, help and plain language

The first launch shows a three-step tutorial: connect, pick one thing, and
where to fix or undo. **Skip** and **Got it** both mark it seen.

- Press **?** in the header (or **F1**) to replay it from step 1.
- **Advanced → Tutorial and preferences → Reset tutorial** shows it again;
  nothing else is reset.
- **Advanced → Glossary** explains adb, APK, DEB, LAN broadcast, Xposed, module,
  manifest, checksum, push update, scrcpy and root.
- Contextual help lines sit under the controls that need them. For example,
  **Push update** says it reinstalls the app over USB with adb and changes the
  phone; **Copy diagnostics** says the text includes the device model and
  serial.

The same terms are also explained in place: APK/DEB/checksum under Updates,
LAN broadcast under Home and Advanced, and the adb read-only guarantee under
Device scan.

## Simple by default, reversible where possible

- Each task card has one primary action; secondary actions are ghost buttons.
- **Push update** is the only action that changes the phone. It always opens a
  confirmation dialog first. If an update misbehaves, reinstall the previous
  APK from Downloads; app data is kept. The dialog and the **Restore guide**
  button both say this.
- **New PIN** keeps the old PIN and offers **Restore previous PIN**.
- **Copy diagnostics** offers **Undo last copy**, which restores the previous
  clipboard.
- Missing adb, a missing phone, no network, a missing updater module, missing
  scrcpy and missing tools all show a plain explanation. Actions that cannot
  work are disabled or replaced with a working link; there are no dead
  buttons.

## Keyboard and accessibility

- **Tab / Shift+Tab** moves through every control; the focus ring is a visible
  2 px accent outline.
- **Enter / Space** activates the focused button or accordion. The dock is also
  keyboard reachable (focus it, then use Left/Right and Enter).
- **Alt+1…5** jumps to Home, Tools, Updates, Advanced or About.
- **Ctrl+K** opens the action search; **F1** opens the tutorial; **Esc** closes
  dialogs and the palette.
- All buttons are at least 44 px tall. Cards use the Vol.4 24 px radius,
  18 px padding, 1 px borders and per-tab accent roles.
- **Advanced → Appearance** holds Light/Dark/System, reduced motion and display
  scale. Reduced motion turns off the page fade, the one-pass sheen and the
  dock slide. The default follows the desktop's animation setting, and
  `UNBOLT_REDUCED_MOTION=1` forces it on. `UNBOLT_THEME=light|dark` overrides
  the detected OS theme for testing.

## Run from source

```sh
python3 desktop/hub.py
```

Only the Python standard library and `tkinter` are required
(`sudo apt install python3-tk` on Debian/Ubuntu). `adb` is optional; when it is
on `PATH` (or at `/usr/lib/android-sdk/platform-tools/adb`) the device scan and
the user-confirmed APK update path work. `scrcpy` is optional for screen
mirroring. No account, no telemetry.

## Tests

The desktop test suite runs offline: no phone, adb, network or external tool is
needed. It uses Xvfb because Tk needs a display.

```sh
python3 -m py_compile desktop/hub.py
xvfb-run -a python3 -m unittest discover -s desktop/tests -v
```

The suite covers the five destinations, exact dark/light tokens, the floating
shell/dock geometry, wordmark clipping, theme switching, aurora caching,
44 px/focus/no-dead-button rules, tutorial persistence and reset, remembered
accordions, blocked states, the read-only scan call shape, the unchanged
install command body, the push confirmation gate, reduced motion and
diagnostics undo.

## Screenshots

```sh
xvfb-run -a -s '-screen 0 1440x900x24' \
    python3 desktop/tests/capture_screenshots.py
```

Output defaults to `/tmp/unbolt-build/desktop-overhaul/hub/`: Home, Tools, Updates,
Advanced and About in dark and light at 1440x900, magnified close-up crops of
the header/hero/dock radii, plus 960x640, 125% scale and command-palette
proofs.
The demo data is fake and no adb or network call is made.

## Build the Linux .deb

The release .deb installs:

```
usr/bin/unbolt-hub
usr/lib/unbolt/hub.py
usr/lib/unbolt/updater.py
usr/share/doc/unbolt-hub/copyright
```

with `usr/bin/unbolt-hub` execing `python3 /usr/lib/unbolt/hub.py`.

## Build the Windows .exe

```sh
pyinstaller --noconfirm UnboltHub.spec
```

The output is `dist/UnboltHub.exe` (one file, windowed).

## Release metadata

- License: GPL-3.0-or-later (see `LICENSE`, `debian/copyright`).
- Security reporting: see `SECURITY.md`.
- Windows Authenticode signing, macOS signing/notarization (if ever packaged), and Linux repo/deb signing are **not configured in-repo**.
