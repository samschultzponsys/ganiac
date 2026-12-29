# Changelog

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
