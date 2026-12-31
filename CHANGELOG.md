# Changelog

## 0.8

- The matching wizard starts with a baseline: pick the app that sounds right, play something in it, and set the volume to where you like it. The other apps are turned up or down to match it, and the baseline itself is left alone
- The result says so if the volume was changed since, or if an app needed so much boost that its loudest moments may sound flat

## 0.7

- Opening the Updates page now checks right away, instead of showing the answer from hours ago
- The matching wizard no longer waits in silence. If it cannot hear an app after 30 seconds, it says so and why, and it no longer depends on the head unit announcing new sounds
- Wizard messages also appear as a short text at the bottom, for head units that hide pop-ups
- Saved logs include what Android reported when an app could not be heard

## 0.6

- New wizard, **Match my apps**: tick your apps, play something in each one when asked, and Gainiac makes them equally loud. Loud apps go down, quiet apps go up. It replaces Calibrate, and there is no main app to choose and no volume to set
- After matching, tap Listen to check an app and use Quieter or Louder without leaving it
- Harder to stop: an extra check shortly after a restart, after being swiped away and after being killed. The notification no longer has a Turn off button, and turning Gainiac off asks first
- Optional PIN to open Gainiac, to turn it off, or both (Settings > PIN lock)
- Shorter, simpler instructions behind the ? button

## 0.5

- A ? button on the main screen explains how to use the app

## 0.4

- No computer needed on head units that grant the audio permission by themselves: letting Gainiac keep running is now one tap

## 0.3

- Runs by itself: starts with the head unit, comes back after sleep, after being killed and after an update, and applies each app's saved gain whenever that app plays
- New main screen with one row per app: gain, - and +, and a switch. The master switch turns everything off and returns audio to stock
- Add app: pick an app before it has played anything
- Settings: start with the head unit, theme, and export or import your levels to copy them to another car
- Updates are checked for in the background, at most every six hours, with one quiet notification for each new version
- A level that calibration was only trying out is no longer kept if Gainiac is killed halfway
- The old test screen is now Settings > Diagnostics

## 0.2

- Calibrate: match your apps to each other. Open each app in turn; Gainiac waits for the sound to settle, suggests a gain, and asks "Is this the right level?" over the top of that app
- Fine-tune from the pop-up with -1 and +1, or match with the car volume and let Gainiac turn that into gain
- Works by ear if levels cannot be measured
- Gain levels are now remembered. Each app's effect still starts switched off after a restart

## 0.1

First test version. Its only job is to find out whether your head unit lets an app change another app's volume.

- Lists the audio sessions that are playing, with app name, package and session ID
- Gain slider from -20 to +20 dB with a peak limiter, for one app at a time or several
- Shows whether the effect is attached, enabled and in control, and the last error
- Test switch to try LoudnessEnhancer instead of DynamicsProcessing
- "Save log" writes a text file to Download/Gainiac
- Updates itself from GitHub: tap the version number
- Dark and light themes

Gain levels are not saved yet. That comes after the in-car test.
