<p align="center"><img src="docs/icon.svg" width="128" alt="Gainiac icon: a speaker firing a lightning bolt"></p>

# Gainiac

Applies a fixed gain to each media app on an Android car head unit, so Emby, YouTube and YouTube Music play at about the same loudness.

**Status: Phase 1, a test version.** It answers one question: does this head unit let one app change another app's volume? Gain levels are remembered, but nothing is switched on by itself yet.

> [!CAUTION]
> Set levels while parked. Start with the head unit volume low when you test a boost.

## Android versions

One APK covers every version. It checks the real Android version when it runs and changes how it works.

| Android | How sessions are found | In-app updates |
|---|---|---|
| 13 (main target), 12, 14 | The `audio` service lists app and session together | No prompt in most cases |
| 10, 11 | Sessions are matched across `media.audio_policy` and `media.audio_flinger` | Android asks you to confirm |
| 9 | Installs, but untested | Android asks you to confirm |

The app shows the real `SDK_INT`, because head units often report a false version in their settings.

## Install

You need a computer with [adb](https://developer.android.com/tools/releases/platform-tools) once per head unit. After that the app updates itself.

1. Download the APK from [Releases](../../releases). Rename it to `gainiac.apk`, or use its real name in the first command.
2. Connect adb to the head unit (see below).
3. Run:

```
adb install -r gainiac.apk
adb shell pm grant com.spazcat.gainiac android.permission.DUMP
adb shell dumpsys deviceidle whitelist +com.spazcat.gainiac
```

The second command lets the app see which app owns which audio session. The third stops Android from putting it to sleep.

### Connecting adb

Turn on developer options first: Settings > About > tap **Build number** seven times. Some units ask for a developer or factory code; ask Eonon support for the one for your model.

**Wi-Fi, Android 11 or later.** Put the computer and head unit on the same network (a phone hotspot works).
1. Developer options > **Wireless debugging** > on > **Pair device with pairing code**.
2. `adb pair IP:PAIRING_PORT`, then type the code.
3. `adb connect IP:PORT`, using the port on the main Wireless debugging screen. It is not the pairing port.

**Wi-Fi, older or cut-down ROMs.** If there is no Wireless debugging menu, turn on **USB debugging** and try `adb connect IP:5555`. Many head units leave that port open.

**USB.** Turn on **USB debugging** and connect a USB-A to USB-A data cable to the head unit's USB port. On many units only one port works, and some need a "USB mode" setting changed from Host to Device.

Check with `adb devices`. Accept the prompt on the head unit's screen.

### Settings that kill background apps

Names differ between Eonon ROMs. Look for these and allow Gainiac in each one you find:

- Settings > Apps > Gainiac > Battery > **Unrestricted**
- Car or Factory settings: **background app limit**, **memory cleaner**, **power management**, **auto-kill on sleep**
- Developer options > **Background process limit** > Standard limit

## Using it

- Play something in another app, then open Gainiac. Pick the session, turn on **Effect**, move the slider.
- The setting applies to every session of that app, including new ones when the next video starts.
- It keeps working in the background. The notification has a **Stop** button.
- **Stop** releases every effect. Audio goes back to stock.
- **Use LoudnessEnhancer instead** is a fallback to try if the normal effect does nothing.
- **Theme**: same as system, dark or light.
- The version number opens the changelog and updates. A dot beside it means a new version is ready. Automatic checks can be turned off there.

## Calibrate

**Calibrate** (beside Rescan) matches your apps to each other. Do it while parked.

1. Tap **Start**. The first time, tap **Allow measuring** first (see below).
2. Open the app that already sounds right and play something typical. The other apps are matched to this one.
3. Gainiac waits for the sound to settle, listens for at least 15 seconds, then asks **Is this the right level?** over the top of that app. Set the car volume where you like it and tap **Yes**.
4. Open the next app. Gainiac suggests a gain and applies it so you can hear it. Adjust with **-1 dB** and **+1 dB**, then tap **Yes**. Repeat for each app.
5. Go back to Gainiac and tap **Finish and save**. **Cancel and undo** puts everything back.

Good to know:

- Play similar things in each app, such as the same song. A quiet film scene and a loud song measure very differently.
- The question waits as long as you need. Changing the volume while it listens starts the reading again.
- If you match an app with the car volume instead, Gainiac works out the gain and asks you to turn the volume back. This only works if the head unit's knob moves Android's own volume.
- If one app needs a lot of boost, Gainiac offers to lower all apps by the same amount, so loud moments are not squashed.
- If the pop-up does not appear, allow notifications for Gainiac, or answer on the Calibrate screen.
- **Measuring needs the microphone permission**, because Android requires it to read how loud an app is. The microphone is not used and nothing is recorded. If you say no, or the head unit blocks it, you calibrate by ear with the same steps.

## In-car test checklist

1. Install and grant `DUMP`.
2. Play Emby. Does its session appear with the right app name?
3. Raise the gain slowly from 0 to +6, then +12 dB. Does it get louder? Does it distort?
4. Does the car's EQ still sound the same, and do EQ changes still work?
5. Is audio still in sync with video?
6. Repeat with YouTube and YouTube Music.
7. Turn the effect off. Does the sound return to normal?
8. Run **Calibrate** with two apps. Does it show a level while it listens? Does the question pop up over the other app? Do the apps match afterwards?
9. Save the log. Do this while Emby is playing with the effect on, so the log shows it.

If nothing gets louder at step 3, turn on **Use LoudnessEnhancer instead** and try again before saving the log.

The log goes to `Download/Gainiac` on the head unit. Copy it to a USB stick with a file manager, or run `adb pull /sdcard/Download/Gainiac`. It lists the names of apps that recently used audio, so read it before posting it in public.

## Updating

Tap the version number, then **Update**. The first time, Android asks you to allow Gainiac to install apps. If your head unit has no screen for that, run this once:

```
adb shell appops set com.spazcat.gainiac REQUEST_INSTALL_PACKAGES allow
```

Gainiac closes when the update is done, so audio is stock until you open it again. The `DUMP` grant is kept.

Updates only install over a build signed with the same key. Builds made before the signing key exists cannot update themselves.

## Uninstall and return to stock audio

Turning an effect off, pressing **Stop**, or uninstalling all return audio to stock. Nothing permanent is changed.

```
adb uninstall com.spazcat.gainiac
```

## Privacy and permissions

No ads, analytics or accounts. The app contacts only GitHub, and only to check for and download updates.

| Permission | Why |
|---|---|
| `DUMP` | See which app owns which audio session. Granted by you over adb |
| `MODIFY_AUDIO_SETTINGS` | Attach the gain effect |
| `RECORD_AUDIO` | Optional. Read how loud an app is during calibration. Nothing is recorded |
| `QUERY_ALL_PACKAGES` | Show app names |
| `FOREGROUND_SERVICE`, `POST_NOTIFICATIONS` | Keep the effect on while another app is open |
| `INTERNET`, `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | In-app updates only |

## Building and releasing

GitHub Actions builds everything.

- **Every push** that changes the app runs the unit tests and uploads an APK to the run's page, under Artifacts. It is kept for 7 days.
- **To release**: raise `gainiacVersion` in `gradle.properties`, add that version to `CHANGELOG.md`, then go to Actions > **Build** > **Run workflow**, tick **Publish this build as a GitHub Release**, and run it. Pushing a tag such as `v0.2` does the same.
- **Emulator test** (manual) runs the app on Android 10, 11, 12, 13 and 14. It measures that gain really changes another app's loudness, and that self-update keeps the `DUMP` grant.

### Create the signing key

Do this once, on your own computer. Android only accepts an update signed with the same key as the installed app.

1. Install Java if you do not have it. On Windows, run `winget install EclipseAdoptium.Temurin.21.JDK` in PowerShell, then open a new window. On Fedora use `sudo dnf install java-21-openjdk-headless`; on Debian use `sudo apt install default-jdk-headless`.
2. Create the key. It asks for a new password. Use a long one from your password manager. Your name and the other questions can be left blank; answer `yes` at the end.

   ```
   keytool -genkeypair -v -storetype PKCS12 -keystore gainiac.p12 -alias gainiac -keyalg RSA -keysize 4096 -validity 20000
   ```

3. Turn the file into text.

   Windows PowerShell (this copies it to the clipboard):

   ```
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\gainiac.p12")) | Set-Clipboard
   ```

   Linux (copy what it prints):

   ```
   base64 -w0 gainiac.p12
   ```

4. In this repo on GitHub: **Settings > Secrets and variables > Actions > New repository secret**. Add two:

   | Name | Value |
   |---|---|
   | `GAINIAC_KEYSTORE_BASE64` | the text from step 3 |
   | `GAINIAC_KEYSTORE_PASSWORD` | the password from step 2 |

5. Run a release as described above. The run summary should say **Signed with your permanent key**.

> [!IMPORTANT]
> **Back up `gainiac.p12` and its password** in two places, such as your password manager and a USB stick. GitHub never shows a secret again. If you lose the key, every head unit needs an uninstall, a reinstall and a new `DUMP` grant.

If the secrets are missing, the build still works but uses a temporary debug key, and the run summary shows a warning. A release made that way is marked as a pre-release and is never offered as an update.

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
