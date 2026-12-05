# Clamshell

A Nintendo 3DS–style home screen for Android. The phone becomes an open clamshell: the top
screen shows the selected app (or a clock), the bottom screen holds a sideways-scrolling icon grid.
Plain Kotlin + framework Views, no libraries.

## Features
- Tap once to show an app on the top screen (it drops in, spins and lands with sparkles), tap again to open it.
- Hold an icon to drag it; drop it on another slot to swap, or drag it to the top screen for App info / Uninstall.
- Pinch or use − / + for 2–7 icon rows. Swipe down for notifications.
- SELECT = settings, HOME = clear selection, START = open the selected app.
- Hinge lights: power, charging, Wi-Fi, and a blinking light when an update is waiting.
- Themes: Basic, Aqua Bubbles, Sunset Drive, Starry Night, Sakura, Pixel Party — each with its own animated
  background and original background music synthesised on the phone.
- **Real 3DS themes**: Settings › Import 3DS theme. Pick a Theme Plaza `.zip`, or `body_LZ.bin` + `BGM.bcstm`.
  Top/bottom textures (static and scrolling), cursor and icon-frame colours and the looping BGM are used.
- 3DS-style System Settings: dual-screen menus with descriptions on the top screen; theme changes apply live.
- Basic colour themes (red, pink, orange, yellow, green, light blue, blue, purple, brown) like the 3DS.
- Optional 3DS-style lock screen (Settings › Lock Screen): clock on top, notification summary and
  "Touch the screen to open" below. It shows over the normal lock screen, which still asks for your
  PIN/fingerprint. Needs "appear over other apps"; notification access is optional.
- Sounds: original built-in UI sounds; imported 3DS themes that include sound effects (CWAV) use them;
  you can also load your own files (select, launch, back, button, tick, drag, drop, return, error).
- Self-updater: checks this repo's `clamshell-v<build>` releases.

## Build
- Push to the `clamshell` branch: GitHub Actions builds a signed release APK and publishes it as
  release `clamshell-v<run+1>` (not marked "latest", so Metro's releases are untouched).
- Locally: `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.
- `clamshell.jks` is a throwaway sideload key kept in the repo (like DualScreen's) so every build installs over
  the last one. Note it's public: anyone could sign an APK with it. To keep it private instead, add a
  `CLAMSHELL_KEYSTORE_B64` secret (base64 of the key) and delete the file from the repo.

## Tests
`./gradlew testDebugUnitTest` renders screenshots to `app/build/shots/`, renders the music to
`app/build/music/`, and checks the theme readers. The BCSTM test compares against ffmpeg output and the
theme test uses files made by `tools/make_theme.py`; both skip when the sample files aren't present.

## Credits
3DS theme layout follows the open-source Usagi 3DS Theme Editor (MIT); BCSTM/DSP-ADPCM decoding follows vgmstream.
Font: Nunito (SIL Open Font License).
