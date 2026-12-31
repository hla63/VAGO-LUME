# Roav Bolt Next for Android

[Français](README.fr.md)

An app that makes the Anker Roav Bolt (R5360) useful again: say "OK Google" or hold its button, ask a question, and Gemini answers aloud. The app is in English, or in French on a phone set to French.

Personal project, not affiliated with Anker or Google.

## What it does

- Connects to the Bolt over Bluetooth, on its own if you want.
- Sends your question to Gemini and plays the answer. The answer pauses while another app speaks, such as navigation, and stops when a call comes in.
- Bolt button: hold for 0.5 s to talk, one press to silence Gemini, two presses to mute or unmute the microphone.
- Drives the Bolt's lights and sounds.
- **Developer** tab: log, step-by-step test, diagnostic tools.

This is a preliminary version: it does not yet place calls, start navigation, control music, or use your messages, contacts, calendar or location. It does not ask for those permissions.

## Install

You need Android 12 or later, the Bolt, and an API key from [Google AI Studio](https://aistudio.google.com/).

1. Install the APK from the [Releases page](../../../releases), or build it (see below).
2. Pair the Bolt in the phone's Bluetooth settings.
3. In the app, allow Bluetooth. In **Settings**, choose the Bolt, turn on **Answer with Gemini** and paste the key.
4. For the phone's **Google** app, remove the "Nearby devices" permission. Otherwise it takes over the connection to the Bolt.
5. With the car parked, run **Developer > Diagnostics > Start the test**.

**Two answers after "OK Google"?** The phone's own assistant heard you too. Use the Bolt's button, or turn off "Hey Google" detection on the phone: the Bolt recognizes the words by itself.

**No sound from the jack?** On the Bolt used for this project, music and hands-free were disabled. **Advanced tools** can enable them. This is a **permanent setting written to the Bolt**, which then restarts.

Do not hold the button for 12 seconds: that resets the Bolt.

## What has been tested

The microphone, "OK Google", the button, the Bolt's sounds and Gemini's answers worked on one real Bolt, with an earlier, fuller version of the app. This preliminary version has only been checked in simulation. Use it at your own risk.

## Privacy

- Your questions are sent to Google as audio. On the free tier, Google may use them to improve its products.
- The API key is encrypted on the phone and never written to the log.
- Your questions are not recorded on the phone. To track down a sound problem, you can turn recording on in **Developer > Diagnostics > Recordings**; the files are then deleted after 7 days, a delay you can change.

## Build

Open this folder in Android Studio with SDK 35, or run `./gradlew :app:assembleDebug`. Decline the "AGP Upgrade Assistant". Tests: `./gradlew :core:test`.

- `core`: Bolt protocol, SBC audio decoder, Gemini session. No Android dependency.
- `app`: screens, Bluetooth, audio.
- Every text is written as `tr("français", "English")` (see `core/.../Lang.kt`). To test the other language, change the app's language in the Android settings (Android 13 or later).

The protocol comes from observing Bluetooth traffic and reading a backup of the Bolt's firmware. The app blocks firmware update messages (group 2) and known permanent settings in its free-form sending tool.
