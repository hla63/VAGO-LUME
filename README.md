# Roav Bolt Next

[Français](README.fr.md)

**Bring your Anker Roav Bolt back to life.** The Roav Bolt (R5360) is a small accessory that plugs into the car's 12 V socket, with its own microphones, a button and a ring of lights, made to talk to Google Assistant. This project connects it to Gemini instead, with an Android app written from scratch.

Say "OK Google" or hold the button, ask your question, and hear the answer through the car's speakers.

![The app's Bolt, Settings and Help screens](images/app-en.png)

*Screens rendered from the app in simulation, with an example answer.*

## Why this project exists

Google dropped support for the Roav Bolt in Google Assistant ([first reported in early 2025](https://androidauthority.com/google-killing-assistant-car-accessories-3524663)), and Anker has abandoned the product.

This repository started with a change of phone. The Bolt had to be paired again, but since support ended, its original setup can no longer be completed on a new device. A perfectly good accessory had become useless.

Roav Bolt Next does without that setup: the usual pairing in Android's Bluetooth settings is enough, and the app takes care of the rest. It also **brings the Bolt's button back to life**: talk, silence the answer, mute the microphone.

## What the app does

- Connects to the Bolt over Bluetooth, on its own if you want.
- Listens through the Bolt's microphones, sends your question to Gemini and plays the answer.
- Lets you ask follow-up questions for 90 seconds.
- Acts on your phone by voice, if you allow it:
  - **Navigation**: "Take me home", with Google Maps or Waze.
  - **Music**: "Play music", "Next", "Louder", or an artist by name.
  - **Calls**: "Call Mary". The phone says the name before calling, and one press on the Bolt cancels.
  - **Location**: "Where am I?"
  - **Calendar**: "What do I have tomorrow?", "Add dentist on Tuesday at 2:30 PM". The phone reads the appointment back and waits for your yes.
- Remembers where you parked when you turn off the ignition, and takes you back on foot.
- Shows what is happening with the Bolt's lights and sounds.
- Walks you through setup one step at a time, and checks the main features with a guided test.
- Has a light and a dark mode, and is available in English and French, depending on the phone's language.

| Bolt button | Action |
|---|---|
| Hold for 0.5 s | Talk to Gemini |
| One press | Silence the answer |
| Two presses | Mute or unmute the microphone |

This is a preliminary version: it does not yet read or send messages, create reminders, or work without Gemini.

## Get started

You need Android 12 or later, a Roav Bolt, and a Gemini API key from [Google AI Studio](https://aistudio.google.com/).

1. Download the APK from the [Releases page](../../releases) and install it.
2. Pair the Bolt in the phone's Bluetooth settings.
3. Open the app and follow the setup: Bluetooth, your Bolt, the Google app, your key, then the features you want. Each permission is explained first, and the optional ones can be skipped.

The [app's guide](app-android/README.md) has the full instructions, including what to do if the jack stays silent, and explains what happens to your data. Do not hold the Bolt's button for 12 seconds: that resets it.

### Avoid conflicts with the phone

- **Remove the "Nearby devices" permission from the phone's Google app.** Otherwise it can take over the connection to the Bolt. In Android's settings: **Apps > Google > Permissions > Nearby devices > Don't allow**.
- **"OK Google" can also wake the phone's own assistant**, and you then get two answers. Use the Bolt's button instead, or turn off "Hey Google" detection in the phone's assistant settings. The Bolt recognizes the words by itself, so it does not need the phone's detection.

Menu names vary from one phone to another.

**Why the Google app gets in the way.** The Bolt accepts only one app at a time. It uses two Bluetooth channels: one for commands (button, lights) and one for your voice. The Google app still knows how to use them, since that was its original role. When it has the "Nearby devices" permission:

1. The Bolt powers on and connects to the phone.
2. The Google app takes both channels.
3. Roav Bolt Next finds them busy: no button, no microphone, no Gemini.

As Google has ended the service, its app holds the place without doing anything with it. Without the permission, it can no longer connect to the Bolt and the channels stay free. This is what happened on the Bolt used for this project: once the permission was removed, the connection worked and Gemini answered.

## How it was made

The Bolt's protocol was never officially documented. It was worked out with the help of Claude, Anthropic's AI, in three steps:

1. **[Back up the firmware](#recovering-the-firmware)** by reading the Bolt's chip through wires soldered to its board.
2. **Understand the protocol** by observing Bluetooth traffic and reading that backup: button, wake word, microphone, lights and sounds. The result is in the **[protocol documentation](ROAV-BOLT-PROTOCOL.md)**.
3. **Write the app**, with its own Bluetooth link, audio decoder and Gemini session.

The app does not replace the Bolt's firmware, and you do not need to open the Bolt to use it.

## Recovering the firmware

You do not need this to use the app. It is for anyone who wants to back up or study their own Bolt:

- **[Step-by-step procedure](ROAV-BOLT-FIRMWARE-BACKUP.md)**: tools, power-up order, commands, settings backup and troubleshooting.
- **[Wiring diagram](Wiring-Roav-Bolt-SeenGreat.png)**: how to connect the Bolt's board to the USB adapter.
- **[Register map](Roav-Bolt-register-map.pdf)** (PDF): the Bolt's internal settings, partly decoded from the backup.

The procedure only reads the Bolt and writes nothing to it. It does require opening the Bolt and soldering wires to its board, at your own risk.

## What is in this repository

| File | Contents |
|---|---|
| [`app-android`](app-android) | Source code of the app, and how to build it |
| [`ROAV-BOLT-PROTOCOL.md`](ROAV-BOLT-PROTOCOL.md) | The Bolt's Bluetooth protocol: connection, messages, and what never to send |
| [`ROAV-BOLT-FIRMWARE-BACKUP.md`](ROAV-BOLT-FIRMWARE-BACKUP.md) | How to back up the firmware, step by step |
| [`Wiring-Roav-Bolt-SeenGreat.png`](Wiring-Roav-Bolt-SeenGreat.png) | Wiring diagram for the backup |
| [`Roav-Bolt-register-map.pdf`](Roav-Bolt-register-map.pdf) | Map of the Bolt's internal settings, partly decoded |
| [`LICENSE`](LICENSE) | GNU General Public License, version 3 |

The firmware itself is not published here: it belongs to its owner.

## Status

The microphone, "OK Google", the button, the Bolt's sounds and Gemini's answers worked on one real Bolt, with a separate, fuller version of the app. The version published here, including setup, navigation, music, calls, calendar and parking, has been checked in simulation only. If you try it, open an [issue](../../issues) to say what works and what does not.

## License

The code and documents in this repository are published under the [GNU General Public License v3](LICENSE). You may use, study, change and share them. If you distribute a modified version, you must publish its source code under the same license. They come without any warranty.

The license does not cover the Bolt's firmware, or the names and trademarks of Anker and Google, which belong to their owners.

Personal project, not affiliated with Anker or Google. Use it at your own risk.
