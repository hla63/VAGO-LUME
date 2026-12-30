# Bluetooth protocol of the Anker Roav Bolt (R5360)

[Français](PROTOCOLE-ROAV-BOLT.md)

December 30, 2026. Firmware studied: 0.5.34.

This document describes how a phone talks to the Roav Bolt: connection, voice, button, lights, sounds. It comes from observing Bluetooth traffic, testing on a single Bolt, and reading a backup of its firmware. Personal project, not affiliated with Anker or Google.

**Level of evidence**, given for each point:

| Mark | Meaning |
|---|---|
| ✅ | Seen on a real Bolt |
| 📖 | Read in the firmware, not tried |
| ❓ | Assumed or unknown |

## 1. Never send these

Some messages change the device or can make it unusable.

| Message | Risk |
|---|---|
| **Group 2, all of it** | Firmware update |
| (5,6) and (5,7) | 📖 Use a memory area that is never initialized: they may write anywhere in RAM |
| (11,2) | 📖 Triggers an internal event chosen by number, so potentially anything |
| (8,1) | 📖 Changes the Bluetooth name |
| (8,5) | 📖 Enters pairing mode |
| (1,7) | 📖 Changes the audio settings and cuts off the current capture |
| (9,4) | ✅ **Permanent write**, then a restart. Useful only once, see section 8 |

Two more precautions:

- **Do not hold the button for 12 s.** This resets the Bolt: pairings and the audio activation are erased.
- **Send complete messages only.** Missing bytes would be taken from the next message, which can form an unintended command.

## 2. Connection

Bluetooth Classic, two RFCOMM channels ✅:

| Channel | Service UUID | Number | Role |
|---|---|---:|---|
| Control, "AudioWear" | `f8d1fbe4-7966-4334-8024-ff96c9330e15` | 20 | Commands, button, status |
| Voice, "AudioWear Voice" | `81c2e72a-0591-443e-a1ff-05f988593351` | 21 | Microphone audio, from the Bolt to the phone |

**Follow this order:**

1. Pair the Bolt with the phone.
2. Open the control channel, then the voice channel.
3. **Once both are open**, send the handshake (section 4) on the control channel.
4. Wait for (3,2) and (9,2). If there is no reply after 3 s, close everything and start again.

If only one channel is open, the Bolt silently discards its replies.

Also worth knowing:

- **Only one app at a time** can hold these channels ✅. On Android, the Google app takes them if it has the "Nearby devices" permission. Remove that permission.
- **Read the voice channel without pausing.** Android handles flow control by itself as long as the app keeps reading.
- **Wait 1 to 2 s** between closing and reopening, so that the Bolt can release the channels.
- **When idle, a message can arrive 0.5 s late**: the link goes into a power-saving mode ✅.

## 3. Message format

The same in both directions and on both channels ✅:

```
byte 0       group
byte 1       command
bytes 2-3    payload length, 16 bits, most significant byte first
bytes 4...   payload, in Protocol Buffers format (empty if length = 0)
```

In this document, `(8,6)` means group 8, command 6, in decimal. Bytes are in hexadecimal, so (1,10) is written `01 0a`.

Example, open the microphone:

```
08 06 00 02 08 01
│  │  │     └──── payload: field 1 = 1
│  │  └────────── length: 2
│  └───────────── command 6
└──────────────── group 8
```

- Messages follow each other with no separator. One Bluetooth read can contain several of them, or only a fragment: they must be reassembled.
- There is no checksum and no acknowledgement. A single wrong length shifts everything after it.
- An unknown command is ignored with no reply 📖.
- Send commands on the control channel. Anything written to the voice channel is ignored 📖.

## 4. Handshake

Sent by the phone as soon as both channels are open ✅:

```
05 0c 00 00                                first write, on its own
```

then, about 30 ms later, as a single block:

```
04 02 00 00                                status request
04 04 00 00   04 11 00 00   04 13 00 00    ignored by this firmware
04 15 00 00   0e 04 00 00                  ignored by this firmware
03 01 00 17 08 a2 03 10 80 c8 af a0 0b     phone information
      1a 0c 45 75 72 6f 70 65 2f 50 61 72 69 73
09 03 00 00                                capabilities request
```

This copies what the original phone sent. The firmware has no handler for (5,12), (4,4), (4,17), (4,19), (4,21) and (14,4) 📖. They are probably unnecessary, but no shortened version has been tried.

Contents of (3,1):

| Field | Value | Meaning |
|---|---|---|
| 1 | 418 | ❓ Constant in the captures |
| 2 | Integer | Unix time in milliseconds, low 32 bits ✅ |
| 3 | `Europe/Paris` | Time zone. Not among the fields this firmware reads 📖 |

**Replies from the Bolt**, within 30 to 90 ms ✅:

- **(3,2)**: device information. Useful: field 4 = firmware version, field 9 = detailed version. **Field 5 = serial number and field 8 = Bluetooth address: do not write them to a log you share.**
- **(9,2)**: `09 02 00 02 08 00`.
- **(4,3)**: `04 03 00 04 10 05 18 64`, power status. Field 3 = 100, probably a percentage ❓. It is sometimes missing: do not require it.

## 5. Voice

### Opening and closing the microphone

| Bytes | Effect |
|---|---|
| `08 06 00 02 08 01` | Opens the microphone ✅ |
| `08 06 00 02 08 00` | Closes the microphone ✅ |

- The Bolt never stops by itself: a stream of more than 9 minutes was observed. The phone has to close it.
- It refuses to open the microphone during a call, or if either channel is closed 📖.
- After closing, wait for (1,3) before reopening: an open command sent too early is lost 📖.

### "OK Google"

The Bolt recognizes the wake word itself. It sends (1,10) on the control channel and opens the microphone on its own ✅:

```
01 0a 00 06 08 ac f4 06 10 01
```

| Field | Meaning |
|---|---|
| 1 | Time since the Bolt started, in ms (here 113,196) ✅ |
| 2 | Always 1 in the logs |

The stream then begins with audio from **before** the detection: 1200 ms at most 📖, 1.19 and 1.26 s measured ✅. To send only the question to an assistant, drop the first 1200 milliseconds. Drop nothing when the phone opened the microphone.

The phone's own assistant may also hear "OK Google" and answer at the same time ✅.

### Sequence on the voice channel

**(1,2), start** ✅

```
01 02 00 15 08 01 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 00
```

| Field | Value seen | Meaning |
|---|---:|---|
| 1 | 0, 1, 2 | Stream number, back to zero at startup (code and logs agree) |
| 4 | 16000 | Sample rate, in Hz |
| 5 | 8 | SBC subbands |
| 6 | 16 | SBC blocks |
| 7 | 24 | SBC bitpool |
| 10 | 0 or 1 | 1 = opened by "OK Google", 0 = opened by the phone |
| 2, 3, 8, 9 | 2, 0, 0, 0 | ❓ |

**(1,4), audio** ✅: `01 04 00 36 0a 34`, then 52 bytes of audio. One message every 8 ms, or 125 per second.

**(1,3), end** ✅: `01 03 00 02 08 01`. Field 1 = 1 or 2, meaning unknown ❓. Plan a fallback end if nothing arrives for 700 ms.

### Decoding the audio

Each 52-byte block is an **SBC frame, mono, 16 kHz, 8 subbands, 16 blocks, bitpool 24, loudness allocation, without its header**. It yields 128 samples.

For an ordinary SBC decoder, put 4 bytes back in front:

```
9c 31 18 <crc> <52 bytes>
```

`crc` is the CRC-8 of the SBC format (polynomial `1d`, initial value `0f`), computed over `31 18` followed by the first 4 bytes of the frame.

The Bolt has two microphones but sends a single track. The audio is clean but quiet: it peaks at -14 dBFS in a capture made indoors.

## 6. Button

Each gesture arrives as (1,9) on the control channel. Field 1 is a list of bytes ✅:

| Gesture | Full message | When |
|---|---|---|
| Press | `01 09 00 04 0a 02 01 02` | Immediately, before any other gesture |
| Short press | `01 09 00 09 0a 07 06 07 08 0b 17 19 1c` | About 0.5 s after the press, once a double press is ruled out |
| Double press | `01 09 00 04 0a 02 1d 1e` | About 0.3 s after the second press |
| Hold | `01 09 00 05 0a 03 18 19 1b` | After 0.5 s, without waiting for release |

- **The button does not open the microphone.** The phone must send (8,6).
- Releasing a held button is not reported 📖: no push-to-talk mode.
- A double press therefore produces three messages: press, press, double press.
- **During a call**, the Bolt answers, rejects and hangs up by itself, without telling the app. Only the double press is still sent 📖: ignore it at that time.
- The numbers in the list are internal action numbers. Comparing the whole list is enough.

## 7. Sounds and lights

Nothing in this section is permanent.

### Sounds stored in the Bolt

| Bytes | Effect |
|---|---|
| `08 0d 00 02 08 01` | Start-of-listening sound ✅ |
| `08 0d 00 02 08 02` | End-of-listening sound ✅ |

### Lights, preset color

```
08 0c 00 07 08 02 12 03 <action> <animation> <color>
```

| Action | Effect 📖 |
|---:|---|
| 0 | Show |
| 1 | Change what is currently shown |
| 2 | Restart the animation. Sent on its own |
| 3 | ❓ |
| 4, 5, 6 | Show, turn off, play once, on a second layer |
| 7 | Turn off. Sent on its own |
| 8 | Play once |

| Animation 📖 | | Color 📖 | |
|---:|---|---:|---|
| 1 | Steady | 0 | White `ffffff` |
| 2 | Fade | 1 | Medium white `646464` |
| 3 | Blink | 2 | Blue `1566f3` |
| 4 | Double pulse | 3 | Orange `ff7c04` |
| 5 | Rotation | 4 | Dim orange `9b4b02` |
| 6 | Rotating breath | 5 | Very faint white `202020` |
| 7 | "Connected" | 6 | Green `00ff00` |

Colors from 7 up are outside the table: do not send them. Be equally careful with animations missing from this table.

Examples:

| Bytes | Expected effect |
|---|---|
| `08 0c 00 07 08 02 12 03 00 04 00` | White double pulse |
| `08 0c 00 07 08 02 12 03 00 05 01` | Rotating medium white |
| `08 0c 00 07 08 02 12 03 00 01 04` | Steady dim orange, seen on the device ✅ |
| `08 0c 00 05 08 02 12 01 07` | Turn off |

Animations 2 and 4 stop by themselves: this project's app restarts them every 1.4 to 2 s. The exact look of the other examples has yet to be noted.

### Lights, free colors 📖

One color per LED, 4 LEDs. Never tried, and the physical order of the LEDs is unknown:

```
08 0c 00 13 08 02 12 0f <action> <animation> ff <4 × red green blue>
```

## 8. Music and calls through the jack

The protocol has **no message for sending audio to the Bolt**. Audio goes through the usual Bluetooth profiles, music (A2DP) and hands-free (HFP). On the Bolt studied, they were disabled from the start.

| Bytes | Effect |
|---|---|
| `09 05 00 00` | Read the state, no risk ✅ |
| `09 04 00 04 08 01 10 01` | **Permanent write**: enables both, then the Bolt restarts ✅ |
| `09 04 00 04 08 00 10 00` | **Permanent write**: disables both, then restarts 📖 |

The reply to the read has the same form: `09 04 00 04 08 01 10 01`, field 1 = music, field 2 = hands-free. A missing field means 0.

Do not send (9,4) again at each connection: once is enough, as long as the Bolt is not reset. You may have to forget the Bolt and pair it again for the phone to see the new profiles ❓.

## 9. Restarts and failures

**Deliberate restart 📖.** If the Bolt sees only the app or only hands-free, with no event for 40 s, it forgets that state. After 40 more seconds idle, it restarts. When it sees both, this timer does not run. One restart observed during a test came at the right time for this mechanism, though this is not proven.

**Detecting a restart ✅.** Two messages give the time since startup: (1,10), field 1, and (5,4). If that time goes backwards, the Bolt has restarted.

```
05 04 00 08 0a 06 08 06 10 9b d5 05        field 1 → { 1: 6, 2: 92827 ms }
```

(5,4) arrived about 0.3 s after each music start (4,8) in the logs.

**Failures 📖.** The Bolt can send (5,2). Field 1 contains text: `CONEXANT DSP CRASH` if the chip that listens for "OK Google" has crashed, or text starting with `dsp/` for the audio processor. It can be empty after an abnormal shutdown.

## 10. Full message list

Fields read from the firmware's tables 📖. **Bold** = required, the rest is optional. "int" = integer (including yes/no values), "bytes" = byte string. A "?" marks an unknown role.

### From the phone to the Bolt

| Message | Fields | Role |
|---|---|---|
| (1,7) | 1: sample rate; 2: bit rate; 3: earlier audio in ms | Audio settings. **Do not send** |
| (1,8) | none | No effect |
| (2,x) | — | Update. **Never send** |
| (3,1) | 1: ?; 2: time | Information request ✅ |
| (4,2) | none needed; 2 to 6: ? | Status request ✅ |
| (4,14) | none | Internal clock request |
| (4,15) | none | Status request, reply (4,16) |
| (5,5) | **1: int** | Enables a text log that nothing fills. Useless |
| (5,6), (5,7) | — | Internal trace. **Do not send** |
| (8,1) | **1: text**; 2: bytes | Bluetooth name. **Do not send** |
| (8,5) | **1: int** | Pairing mode. **Do not send** |
| (8,6) | **1: 1 or 0**; 2: ? | Microphone ✅ |
| (8,11) | none | Asks to open the phone's assistant. Probably blocked by a setting in the Bolt |
| (8,12) | **1: 2**; 2: bytes | Lights ✅ |
| (8,13) | 1: 1 or 2; 2: ? | Sounds ✅ |
| (9,2) | 1 to 3: int | ? |
| (9,3) | none | Capabilities request ✅ |
| (9,4) | 1: music; 2: hands-free | **Permanent write** ✅ |
| (9,5) | none | Reads these two settings ✅ |
| (11,1) | none | Test, trace only |
| (11,2) | 1: int | Internal event. **Do not send** |
| (12,1) | **1: int**; **2: bytes** | Bluetooth Low Energy (BLE) write. Avoid |
| (12,3) | **1: int** | BLE read |
| (12,7) | 1 to 3: int | Active only over BLE |

Any other command is ignored.

### From the Bolt to the phone

| Message | Fields | Role |
|---|---|---|
| (1,2) | **1: stream number**; 2 to 10 | Voice start ✅ |
| (1,3) | **1: ?** | Voice end ✅ |
| (1,4) | 1: bytes | Audio ✅ |
| (1,9) | 1: list, 8 at most | Button ✅ |
| (1,10) | 1: time in ms; 2: 1 | "OK Google" ✅ |
| (2,4), (2,6) | — | Update |
| (3,2) | see below | Device information ✅ |
| (4,3) | 2: ? (5 seen); 3: percentage ❓; 4 to 6: ? | Power status ✅ |
| (4,8) | 1: int (1 seen) | Music start ✅ |
| (4,9) | none | Music end ✅ |
| (4,13) | **1: int** | Internal clock |
| (4,16) | 1: int | Reply to (4,15) |
| (5,1) | **1: text**; **2: int** | Text log |
| (5,2) | 1: text; 2 to 7: data | Failure |
| (5,4) | 1: list of { **1: int**; **2: time in ms** } | Dated diagnostic ✅ |
| (5,8) | 1 to 3: int; 4: bytes | Internal trace |
| (8,3) | **1: int** | ? |
| (9,2) | 1: int (0 seen); 2, 3: ? | Capabilities ✅ |
| (9,4) | 1: music; 2: hands-free | Reply to (9,5) ✅ |
| (12,2), (12,4), (12,5), (12,6) | — | BLE services |

Five messages exist in the code with no direct call found: (1,6), (4,5), (4,7), (4,12) and (5,9). They are probably never sent.

**Details of (3,2)**: 4 = version; 5 = serial number; 8 = Bluetooth address in three parts; 9 = detailed version. Also present, role unknown: 1, 2, 12, 15, 16, 17 and 19. Fields 6, 7, 10, 11, 13, 14 and 18 are defined but have never been seen.

## 11. Example: asking a question with the button

| Direction | Message | Step |
|---|---|---|
| ← | `01 09 00 04 0a 02 01 02` | Button pressed |
| ← | `01 09 00 05 0a 03 18 19 1b` | Held for 0.5 s |
| → | `08 06 00 02 08 01` | Open the microphone |
| ← voice | (1,2), then (1,4) every 8 ms | The question |
| → | `08 0d 00 02 08 01` | Start sound, optional |
| → | `08 06 00 02 08 00` | End of the question |
| ← voice | (1,3) | Microphone closed |
| → | `08 0d 00 02 08 02` | End sound, optional |
| | | The answer is played like any other phone audio |

## 12. Still unknown

- The meaning of the fields marked "?".
- The minimal handshake.
- The physical order of the LEDs and the exact look of each animation.
- How another unit or another firmware version behaves: everything comes from a single Bolt running 0.5.34.
- The Bluetooth Low Energy side, not studied. Do not write anything to it.
