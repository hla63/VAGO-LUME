# Roav Bolt Next for Android

[Français](README.fr.md)

An app that makes the Anker Roav Bolt (R5360) useful again: say "OK Google" or hold its button, ask a question, and Gemini answers aloud. The app is in English, or in French on a phone set to French.

Personal project, not affiliated with Anker or Google.

## What it does

- Connects to the Bolt over Bluetooth, on its own if you want.
- Sends your question to Gemini and plays the answer. The answer pauses while another app speaks, such as navigation, and stops when a call comes in.
- Bolt button: hold for 0.5 s to talk, one press to silence Gemini, two presses to mute or unmute the microphone.
- Voice actions, each needing a permission you can refuse: start navigation (Google Maps or Waze), control music, call a contact, read your location, check your calendar or add an appointment.
- Remembers where you parked when the connection to the Bolt drops, and opens walking directions to it.
- Drives the Bolt's lights and sounds.
- Light, dark or automatic mode, in **Settings > Appearance**.
- **Developer** tab: log, step-by-step test, diagnostic tools.

This is a preliminary version: it does not yet read or send messages, create reminders, or work without Gemini.

## Install

You need Android 12 or later, the Bolt, and an API key from [Google AI Studio](https://aistudio.google.com/).

1. Install the APK from the [Releases page](../../../releases), or build it (see below).
2. Pair the Bolt in the phone's Bluetooth settings.
3. Open the app: the setup takes you through Bluetooth, choosing the Bolt, the phone's **Google** app, the Gemini key, a first question and the optional features. You can go through it again from **Help**.
4. Do not skip the Google app step: with its "Nearby devices" permission, it can take over the connection to the Bolt.
5. With the car parked, run **Developer > Diagnostics > Start the test**.

### Voice actions

They are in **Settings > Voice actions**, where you can also turn them all off.

| You say | What you need |
|---|---|
| "Take me home" | Display over other apps, and your home address in the settings. If the phone is locked, unlock it to open the map. |
| "Play some Daft Punk" | A music app chosen in the settings. Some apps refuse to be controlled: they then open on the screen. |
| "Call Mary" | Contacts and phone. The app never calls a name that only sounds similar. |
| "Where am I?" | Precise location. For a Bolt that connects on its own, choose "Allow all the time". Weather and shops also need **Google Search**, in the Gemini settings. |
| "What do I have tomorrow?" | Calendar. Appointments can be added, not changed or deleted. |

**Android refuses, "restricted setting"?** This is normal for an app installed outside the Play Store. Open the app's Android settings, tap ⋮ at the top right, then **Allow restricted settings**.

**Two answers after "OK Google"?** The phone's own assistant heard you too. Use the Bolt's button, or turn off "Hey Google" detection on the phone: the Bolt recognizes the words by itself.

**No sound from the jack?** On the Bolt used for this project, music and hands-free were disabled. **Advanced tools** can enable them. This is a **permanent setting written to the Bolt**, which then restarts.

Do not hold the button for 12 seconds: that resets the Bolt.

## What has been tested

The microphone, "OK Google", the button, the Bolt's sounds and Gemini's answers worked on one real Bolt, with a separate, fuller version of the app. This preliminary version, including setup, voice actions and parking, has only been checked in simulation. Try the voice actions with the car parked first. Use it at your own risk.

## Privacy

- Your questions are sent to Google as audio. On the free tier, Google may use them to improve its products.
- Your contacts, and your home and work addresses, are not sent to Gemini. The name you say is, like the rest of your question. A navigation address goes to the map app.
- Your location is read only when a question needs it, then sent to Google. So are the appointments in the period you ask about. The list of hard-to-recognize place names is sent with your questions.
- The place where you parked stays on the phone until you ask for directions.
- The API key is encrypted on the phone and never written to the log.
- Your questions are not recorded on the phone. To track down a sound problem, you can turn recording on in **Developer > Diagnostics > Recordings**; the files are then deleted after 7 days, a delay you can change.

## Build

Open this folder in Android Studio with SDK 35, or run `./gradlew :app:assembleDebug`. Decline the "AGP Upgrade Assistant". Tests: `./gradlew :core:test`.

- `core`: Bolt protocol, SBC audio decoder, Gemini session. No Android dependency.
- `app`: screens, Bluetooth, audio.
- Every text is written as `tr("français", "English")` (see `core/.../Lang.kt`). To test the other language, change the app's language in the Android settings (Android 13 or later).

Published under the [GNU GPL v3](../LICENSE).

The protocol comes from observing Bluetooth traffic and reading a backup of the Bolt's firmware. The app blocks firmware update messages (group 2) and known permanent settings in its free-form sending tool.
