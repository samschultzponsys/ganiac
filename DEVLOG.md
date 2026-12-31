# Devlog

Working notes for the next session. No GitHub issues exist yet.

## State

The app is feature complete. The original plan was to wait for in-car results first; the owner chose to build it all now. **No head unit has been tested yet.** They will send a log saved by the app.

0.3 is the first release signed with the permanent key (certificate SHA-256 starts `8d8c339f`). Every later release must show the same certificate.

Emulator test, 2026-12-30, Android 10, 11, 12, 13 and 14: all pass. Gains came back after a self-update, a kill and a reboot without opening the app. +6, +12 and -10 dB were measured exactly on another app's audio, turning off and stopping return to stock, and self-update keeps `DUMP`. If one version fails with "could not connect to TCP port 5554", the emulator download broke; rerun that job.

Not tested anywhere: the GitHub download half of the updater against a real newer release (none exists yet), real apps such as Emby, and any real head unit.

## What the car has told us

- 0.6: the wizard sat on Chrome for 3 minutes without a word. Cause unknown. 0.7 added polling, toasts and a reason after 30 seconds, and the owner then reported that it works in preliminary testing.
- The owner's head unit showed `DUMP` as granted after a plain sideload of an early version, with no adb used. The ROM seems to grant it at install. An in-app adb client was considered for units that do not; it is not built, because this one does not need it. The owner does not want to use adb at all.

## Decisions

- **INTERNET permission.** The spec said none, then required in-app updates, which cannot work without it. It is used only in `update/`.
- **Build on push.** The spec asks for it, so it overrides the CLAUDE.md default. The repo is public, so Actions minutes are free. Docs-only pushes are skipped.
- **Debug-signed releases are pre-releases.** `releases/latest` skips them, so the updater never offers an APK that cannot install. Publishing again after the secrets exist replaces the APK on the same tag.
- **versionCode = run number of `build.yml`.** Do not rename or recreate that workflow file: the counter would restart at 1 and updates would be refused.
- **Session sources.** `audio` is best on Android 12+ because it prints session, UID and state on one line. On 10/11 it has no session ID, so `media.audio_policy` (session and UID) and `media.audio_flinger` (session and PID) are joined. All three are read and merged on every version. Formats were checked against AOSP 10 to 14 source.
- **No code from RootlessJamesDSP** (GPL-3.0). It was not consulted; everything comes from AOSP.
- **Gain is set per app, not per session**, so it survives the new session each video creates. Saved with its switch as one JSON string, the same format as the export file (`SettingsFile`).
- **DynamicsProcessing variant** must be `FAVOR_FREQUENCY_RESOLUTION`. AOSP rejects the other one with "bad parameter value". Found by the emulator test.
- **Effects are never attached to session 0 or below**; `GainEffect.create` refuses.
- **Matching wizard** (`calibrate/`). 0.2 to 0.5 had "Calibrate" with a reference app and questions about the volume; the owner found it very confusing, so 0.6 replaced it. `Matcher` is a pure state machine with unit tests; `MatchController` feeds it. Since 0.8 (owner's request) the user picks a baseline app and a comfortable volume first; the baseline stays at 0 dB and the rest are matched to it. Every app is listened to at 0 dB. The volume is only read, never set. Levels come from `Visualizer` on the app's own session, never session 0. AOSP runs Visualizer first in the chain, and DynamicsProcessing takes over the volume step, so readings do not depend on the volume. LoudnessEnhancer does not, so the volume is subtracted there.
- **Messages over other apps are heads-up notifications**, not an overlay, because an overlay needs another special grant.
- **PIN** (`Pin.kt`): salted PBKDF2 hash in its own preferences file, never exported. `PinLock` covers every activity through lifecycle callbacks, with 30 seconds of grace and none of it while matching. Force stop and uninstall cannot be blocked by a normal app.
- **The service takes the microphone type only while listening**, since Android 11+ may block background metering without it.
- **Staying alive**: sticky foreground service, `StartReceiver` (boot, quick boot, after an update), and `KeepAliveJob` about every 15 minutes plus once within 90 seconds after a boot, swipe or stop. Android 12+ may refuse a background start unless the app is on the battery whitelist, so the main screen offers Android's own pop-up until it is. Waking rescans, which repairs dead effects.
- **`Prefs.active` is the master switch.** Off stops the service and cancels the job.
- **Levels are not saved until matching is done** (`setControl(save = false)`), so a kill halfway keeps the old levels.
- **`docs/make-signing-key.html`** is self-contained with node-forge inlined, and a CSP blocks all network use. Its output was checked with keytool and apksigner.
- **No AppCompat or Compose.** The only runtime dependency is the Kotlin standard library.
- **Repo name** is `ganiac`; the app is Gainiac. `UPDATE_REPO` in `app/build.gradle.kts` is the only place it matters. GitHub redirects after a rename.
- **Icon**: the owner picked "Loud bolt" (white speaker, yellow bolt, red tile). App files: `ic_launcher_foreground.xml`, `ic_notification.xml`, `icon_*` colours. Repo files: `docs/icon.svg`, `icon-512.png`, `social-preview.png`.

## Layout

- `audio/SessionDumpParser.kt` pure parser, unit tested against `app/src/test/resources`
- `audio/DumpReader.kt` reads a service dump through its binder, then `dumpsys` as fallback
- `audio/GainEffect.kt`, `SessionEffect.kt` one effect, its ramp and its error handling
- `audio/GainEngine.kt` scanning and matching effects to sessions
- `calibrate/` matching steps, level meter and pop-ups
- `update/` GitHub release check, download, install
- `tonefixture/` and `scripts/emulator-test.sh` emulator proof, never shipped

## Open

- Does the Eonon ROM honour the effect at all? Only the car can answer.
- The GitHub half of the updater has not run for real yet. The first release after 0.3 is the first chance: check that a unit on 0.3 finds and installs it.
