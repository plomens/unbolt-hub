# Unbolt Hub (Android)

Local-first control panel for the Unbolt ecosystem: device dashboard, one-tap tool launcher,
updates, activity, search and the Playground.

- **Navigation:** five destinations — Home, Appearance, Playground, Tools and More. Activity and
  Settings live under More; Advanced adds search and extra detail. Updates lives inside Tools.
- **Modes:** Simple is the default main path. Advanced restores the full surface; accordions
  remember whether they were open.

- **Package:** `com.unbolt.hub`
- **Version:** 0.19.46 (versionCode 190)
- **SDK:** minSdk 24 · targetSdk 37 · compileSdk 37
- **Stack:** Java 17, Gradle 9.8.2, AGP 9.4.1, Material 3 (views)

## Playground

Nine offline toys built from the phone's own hardware:

- **Tilt Maze** — accelerometer maze with local best time and haptics.
- **Field** — magnetometer gauge with baseline calibration.
- **Pulse** — camera/torch PPG estimate, processed on-device; experimental and not a medical device.
- **Buzz** — four-track haptic sequencer with presets.
- **Gravity** — gyroscope/accelerometer sandbox with throwable orbs and five gravity modes.
- **Reaction** — random-delay reaction timer with a local best time and false-start detection.
- **Rhythm** — growing repeat-the-pattern game with a local best round.
- **Plasma** — touch-driven particle cloud with a shockwave on release.
- **Sandbox** — falling-sand grain simulation that piles, slides and wipes clean.

The app works without root, an account or a network connection. Optional hardware is declared
`required="false"`; each toy shows an unavailable state when the phone cannot run it.

## Licence

GPL-3.0-or-later — full text in `LICENSE`, and every APK carries the same text
as `assets/LICENSE`. Source: <https://codeberg.org/getbacktoyahroots/unbolt-hub>.

`NOTICE` lists the third-party components (AndroidX, Material Components,
python-qrcode for the desktop app) with their licences and copyright holders.
Those components keep their own terms; Unbolt Hub's own code is
GPL-3.0-or-later.

"Unbolt", "Unbolt One", "Unbolt Hub" and the other family names are trademarks
of Unbolt Inc.; the GPL grants rights to the code only — see "Brand and
trademark" below.

## Build

```sh
export JAVA_HOME="$HOME/.gradle/jdks/eclipse_adoptium-21-amd64-linux.2"   # JDK 21
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

For an unsigned F-Droid build:

```sh
./gradlew :app:assembleRelease -Punsigned
```

The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`; the unsigned release lands in
`app/build/outputs/apk/release/app-release-unsigned.apk`.

`local.properties` must point at an Android SDK with platform 35+ installed:

```properties
sdk.dir=/usr/lib/android-sdk
```

## Layout

```
app/src/main/java/com/unbolt/hub/
  MainActivity.java          five-destination shell (Activity/Settings under More)
  SearchActivity.java        global search
  core/                      device facts, tools, updates, PolyQon provider, activity log
  ui/                        fragments, adapters and view helpers
  play/                      Playground toys, sensor views and camera PPG
app/src/main/assets/versions.json   bundled ecosystem manifest (offline updates)
app/src/test/                JVM unit tests
fastlane/metadata/           F-Droid / store listing metadata
```

## Privacy

No analytics, no auto-report, no tracking pixel. The app talks to the project's
own static site twice, and to nothing else: the startup ecosystem notice (the
same `versions.json` the update check reads, fetched once per launch so release
notes can reach users without shipping a build), and the explicit "Check for
updates" action. Camera frames used by Pulse are
processed in memory and never saved or uploaded. The app requests CAMERA only
when Pulse starts and remains usable if permission is denied.


## Brand and trademark

"Unbolt", "Unbolt Home", "Unbolt Hub", "PolyQon", "RootForge", "Orbit", the
bolt mark and the UNBOLT INC. wordmark are trademarks of Unbolt Inc. The
open-source licence above covers the **code only** — it grants no rights to
these names or logos. Forks and derivatives must use their own name, logo and
branding, and must not present themselves as official Unbolt builds.

See `BRAND-POLICY.md` for the full policy.
