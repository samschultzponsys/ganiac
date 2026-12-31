<p align="center"><img src="docs/icon.svg" width="128" alt="Gainiac icon: a speaker firing a lightning bolt"></p>

# Gainiac

Applies a fixed gain to each media app on an Android car head unit, so Emby, YouTube and YouTube Music play at about the same loudness.

**Status: feature complete, but not yet proven in a car.** It works on Android 10 to 14 emulators. Whether a given head unit's ROM lets one app change another app's volume can only be tested on that unit.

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

1. On the head unit, download the APK from [Releases](../../releases/latest) and open it. Android may ask you to allow installs from your browser or file manager.
2. Open Gainiac. If it shows **Keep Gainiac running**, tap **Allow**.
3. If it shows **One more setup step**, the head unit did not grant the `DUMP` permission by itself. See below.

After that the app updates itself.

### If the DUMP permission is missing

`DUMP` lets the app see which app owns which audio session. Some head units grant it by themselves when the app is installed. Others need this once, from a computer with [adb](https://developer.android.com/tools/releases/platform-tools):

```
adb shell pm grant com.spazcat.gainiac android.permission.DUMP
```

Without it, only apps that announce their audio sessions are listed.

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

Set it up once. After that Gainiac starts with the head unit, stays in the background, and applies each app's gain whenever that app plays.

- **Main screen**: one row per app. **-** and **+** change the gain by 1 dB, and the switch turns that app on or off. Anything that is playing shows up by itself; **Add app** adds one that is not. Tap a name to remove it.
- **Master switch** (top right): off releases every effect, so audio is stock, and nothing runs in the background. Your levels are kept.
- **Settings**: start with the head unit, theme, updates, and diagnostics.
- **Copy levels to another car**: **Export** saves `gainiac-settings.json` to `Download/Gainiac`. Put it on the other head unit and use **Import** there. It replaces the levels on that unit. If a unit has no file picker, the app shows where to copy the file with adb.
- **?** explains how to use the app.
- The version number opens the changelog and updates. A dot beside it means a new version is ready.

**Diagnostics** (in Settings) lists the raw audio sessions and what Android reports about each effect. It also has **Save log** and **Use LoudnessEnhancer instead**, a fallback to try if the normal effect does nothing.

## Match my apps

This wizard makes your apps as loud as the one you like best. Do it once, while parked.

1. Tap **Match my apps** and tick the apps you use.
2. Pick the baseline: the app that sounds right to you. It stays as it is, and the others are matched to it.
3. Open it, play something typical, and turn the volume to where you like it. After about 20 seconds, tap **Volume is good**.
4. For each other app, tap **Open**, play something, and keep it playing for about 20 seconds. A message says when to go on to the next one.
5. That is it. The other apps are turned up or down to match, and the levels are saved.

To check an app, tap **Listen**. A pop-up over that app has **Quieter** and **Louder**. **Undo** puts back the levels you had before.

Good to know:

- Changing the volume does not disturb the measuring. Leaving it alone just makes it easier to hear the result. After the baseline, you can open the apps in any order.
- Play similar things, such as the same song. A quiet film scene and a loud song measure very differently, and so does a loud ad.
- If an app needs a big boost to reach the baseline, a limiter holds back its loudest moments so they do not distort. The wizard tells you when that is likely. Matching to a quieter app avoids it.
- **Listening needs the microphone permission**, because Android requires it to read how loud an app is. The microphone is not used and nothing is recorded. If you say no, or the head unit blocks it, the wizard lets you set the levels by ear.

## Keeping it running, and the PIN

Gainiac starts with the head unit and Android restarts it if something kills it. It also checks on itself shortly after a restart, after being swiped away, and about every 15 minutes. Allow **Keep Gainiac running** so Android lets it do all of that.

**Settings > PIN lock** can ask for a PIN to open Gainiac, to turn it off, or both. After five wrong tries it waits 30 seconds.

No normal app can stop someone from using **Force stop** or **Uninstall** in Android's own settings. After a force stop, Android keeps Gainiac off, even after a restart, until someone opens it. If you forget the PIN, clear Gainiac's data in Android's settings. That also removes your levels.

## In-car test checklist

1. Install and open Gainiac. Does **Settings > Diagnostics** say `DUMP` is granted?
2. Play Emby. Does its session appear with the right app name?
3. Press **+** slowly to raise the gain from 0 to +6, then +12 dB. Does it get louder? Does it distort?
4. Does the car's EQ still sound the same, and do EQ changes still work?
5. Is audio still in sync with video?
6. Repeat with YouTube and YouTube Music.
7. Turn the effect off. Does the sound return to normal?
8. Restart the head unit, and separately let it sleep and wake. Without opening Gainiac, play an app that has a gain. Is the gain still applied?
9. Run **Match my apps**. Do the messages pop up over the other apps? Do the apps sound equally loud afterwards?
10. Save the log from **Settings > Diagnostics**. Do this while Emby is playing with the effect on, so the log shows it.

If nothing gets louder at step 3, open **Settings > Diagnostics**, turn on **Use LoudnessEnhancer instead** and try again before saving the log.

The log goes to `Download/Gainiac` on the head unit. Copy it to a USB stick with a file manager, or run `adb pull /sdcard/Download/Gainiac`. It lists the names of apps that recently used audio, so read it before posting it in public.

## Updating

Tap the version number, then **Update**. The first time, Android asks you to allow Gainiac to install apps. If your head unit has no screen for that, run this once:

```
adb shell appops set com.spazcat.gainiac REQUEST_INSTALL_PACKAGES allow
```

Gainiac closes for a moment when the update is done, then starts again by itself. Your levels and the `DUMP` grant are kept.

It checks GitHub at most every six hours: when it starts, when the head unit wakes, and when you open it. Opening the updates page always checks. You get one quiet notification for each new version. Automatic checks can be turned off on the same screen.

Updates only install over a build signed with the same key. Builds made before the signing key exists cannot update themselves.

## Uninstall and return to stock audio

Turning an app off, turning Gainiac off, or uninstalling all return audio to stock. Nothing permanent is changed.

```
adb uninstall com.spazcat.gainiac
```

## Privacy and permissions

No ads, analytics or accounts. The app contacts only GitHub, and only to check for and download updates.

| Permission | Why |
|---|---|
| `DUMP` | See which app owns which audio session. Granted by the head unit, or by you over adb |
| `MODIFY_AUDIO_SETTINGS` | Attach the gain effect |
| `RECORD_AUDIO` | Optional. Read how loud an app is while matching. Nothing is recorded |
| `QUERY_ALL_PACKAGES` | Show app names |
| `RECEIVE_BOOT_COMPLETED` | Start with the head unit |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Show the **Keep Gainiac running** pop-up |
| `FOREGROUND_SERVICE`, `POST_NOTIFICATIONS` | Keep the effect on while another app is open |
| `INTERNET`, `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | In-app updates only |

## Building and releasing

GitHub Actions builds everything.

- **Every push** that changes the app runs the unit tests and uploads an APK to the run's page, under Artifacts. It is kept for 7 days.
- **To release**: raise `gainiacVersion` in `gradle.properties`, add that version to `CHANGELOG.md`, then go to Actions > **Build** > **Run workflow**, tick **Publish this build as a GitHub Release**, and run it. Pushing a tag such as `v0.2` does the same.
- **Emulator test** (manual) runs the app on Android 10, 11, 12, 13 and 14. It measures that gain really changes another app's loudness, that the wizard matches two apps, that the PIN lock works, that self-update keeps the `DUMP` grant, and that gains come back by themselves after an update, a kill and a reboot.

### Create the signing key

Do this once, on your own computer. Android only accepts an update signed with the same key as the installed app.

1. Open [make-signing-key.html](docs/make-signing-key.html), press the **Download raw file** button, and open the downloaded file in Chrome, Edge or Firefox.
2. Press **Make my key** and follow the page. It downloads `gainiac.p12`, makes a password, and copies each value for GitHub. The page blocks its own network access, so the key stays on your computer.
3. On GitHub, under **Settings > Secrets and variables > Actions**, there should now be two secrets: `GAINIAC_KEYSTORE_BASE64` and `GAINIAC_KEYSTORE_PASSWORD`.
4. Run a release as described above. The run summary should say **Signed with your permanent key**.

> [!IMPORTANT]
> **Back up `gainiac.p12` and its password** in two places, such as your password manager and a USB stick. GitHub never shows a secret again. If you lose the key, every head unit needs an uninstall, a reinstall and a new `DUMP` grant.

<details><summary>Making the key with Java instead</summary>

```
keytool -genkeypair -v -storetype PKCS12 -keystore gainiac.p12 -alias gainiac -keyalg RSA -keysize 4096 -validity 20000
```

Then turn the file into text for `GAINIAC_KEYSTORE_BASE64`. On Linux:

```
base64 -w0 gainiac.p12
```

In Windows PowerShell, which copies it to the clipboard:

```
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\gainiac.p12")) | Set-Clipboard
```

</details>

If the secrets are missing, the build still works but uses a temporary debug key, and the run summary shows a warning. A release made that way is marked as a pre-release and is never offered as an update.

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
