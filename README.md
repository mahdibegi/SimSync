# SimSync (Android)

Sync SMS, call history, contacts and incoming-call events from your Android phone to your
iPhone over a direct Bluetooth LE link — end-to-end encrypted, no server, no license.

## What it does

- New incoming SMS are forwarded to the iPhone instantly (`sms.in`)
- On the iPhone's request, the newest 50 SMS and 100 calls are sent as a snapshot (`history.snapshot`)
- Incoming / active / ended call events are emitted (`call.incoming`, `call.active`, `call.ended`) so the iPhone can ring via CallKit
- SMS you write on the iPhone are sent from this phone's SIM (`sms.send`, dual-SIM aware via `sub`)
- Calls you start on the iPhone dial from this phone (`call.dial`)
- A live call can be answered, ended, muted and put on speaker from the iPhone (`call.answer`, `call.hangup`, `call.mute`, `call.speaker`, `call.console`)
- MMS are mirrored with their text and attachment list (`mms.in`, `history.snapshot`), and an attachment is
  streamed in base64 chunks on request (`mms.part.req` → `mms.part`); images are downscaled to 900 px JPEG
- Group threads keep their Android thread id, senders and participants, so they arrive as one conversation
  on the iPhone; a reply goes out from this SIM to every participant (`sms.send` with `participants`)
- While the iPhone is out of range, events are parked in a persistent outbox (`Outbox`) and delivered in
  order when it returns; a watchdog re-arms BLE advertising every minute, on disconnect, and when
  Bluetooth is switched back on. The foreground service is sticky, restarts on task removal, on boot and
  after an update, and the app offers the battery-optimisation exemption so Doze does not pause it.
- Sync settings live on the Android phone and are edited from the iPhone (`settings.req`, `settings.set`,
  `settings.state`): the default SIM used for replies, silent contacts whose messages and calls are not
  mirrored, and toggles for syncing SMS, calls and contact names/photos.

## Pairing

Open the app on both phones. Show the QR on one, scan it with the other.
The QR carries a device id and an ECDH P-256 public key; both sides derive
AES-256-GCM session keys with HKDF. Keys never leave the phones.

## Build

```
./gradlew :app:assembleDebug
```

Requires Android SDK 34, JDK 17. `minSdk` is 33 (Android 13+).

## Permissions

SMS (read/send/receive), call log, phone state, contacts, calls, camera (QR),
notifications, Bluetooth (scan/connect/advertise), foreground service.
Nothing is uploaded; all sync traffic stays between the two paired phones.

## Calls

The call itself stays on the Android phone — SIM, telephony and voice audio never
leave it, because stock Android does not let a normal app capture the far end of a
call or inject audio into the uplink.

The iPhone works as the call console instead. Over the same encrypted BLE link it
asks the Android phone to:

- answer a ringing call (`call.answer`, via the hidden `answerRingingCall` where the OEM allows it)
- hang up (`call.hangup`, `endCall`)
- switch the speakerphone on or off (`call.speaker`)
- mute or unmute the microphone (`call.mute`)

The Android phone reports back with `call.console` (active, speaker, muted) whenever
the state changes, so the iPhone always shows the truth. Put the Android phone on
speaker when you want to talk from your iPhone. If the OEM does not implement
`answerRingingCall`, the app sends `call.answer.error` and the call is answered on
the Android phone.
