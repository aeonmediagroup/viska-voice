# Viska Voice

Viska Voice is a voice input method for Android. It records your speech and sends it over your
private Tailscale network to your own computer running Viska Desktop in host mode, where it is
transcribed (and optionally proofread) and typed into whatever field you are in.

## Requirements

- Viska Desktop 0.7 or later with host mode turned on, on a machine with a good GPU (any machine
  works, but a GPU is much faster).
- Tailscale on both the phone and the computer.
- Android 9 or later.
- A keyboard with a voice key, for example FUTO Keyboard.

## Privacy

- Audio goes only to your own host over your private Tailscale network.
- No cloud service, no telemetry, no analytics, no accounts.
- The pairing token is stored locally on the phone, in the app's private storage.

The app has a Swedish privacy note in Settings and an "Om appen / Licenser" screen.

## Install and pair

1. Download `viska-voice-<version>.apk` from getviska.app and check it against the published
   SHA-256 checksum. The signing certificate fingerprint is listed below.
2. Open the file on the phone and allow installing from that source when asked.
3. Open Viska Voice, allow the microphone, and enable it as an input method.
4. In Viska Desktop, turn on host mode and show the pairing QR code.
5. In Viska Voice, tap "Skanna QR-kod" (or copy the pairing link and tap "Klistra in länk").
   Confirm the pairing and run "Testa anslutning".

The server list starts empty; nothing is preconfigured.

### Verify the download

```
sha256sum -c viska-voice-0.4.0.apk.sha256
apksigner verify --print-certs viska-voice-0.4.0.apk
```

Signing certificate SHA-256 fingerprint:

```
B9:CD:92:B0:92:98:9E:2A:04:3F:6B:06:46:10:7B:69:0C:47:B9:EC:A0:E6:0D:87:B3:5A:AF:A9:FB:FF:C3:EA
```

## FUTO Keyboard setup

1. In FUTO Keyboard: Settings, Voice input, turn on "Disable built-in voice input".
2. Turn off other voice input methods (for example FUTO Voice Input) under System, Keyboard,
   On-screen keyboard. FUTO picks the first voice method it finds.
3. Tap the microphone key in FUTO to start Viska Voice.

Known limitation: the language selected with FUTO's globe key is not visible to other apps, so
Viska Voice cannot follow it. Use the SV/EN chip in the Viska Voice panel to switch language.

## Build from source

Requires JDK 17 and the Android SDK (set `sdk.dir` in `android/local.properties`).

```
cd android
./gradlew testDebugUnitTest lint assembleDebug
```

A signed release build (`assembleRelease`) needs `android/keystore/keystore.properties` pointing at
your own keystore; the keystore is not part of the repository. Without it the release APK is
unsigned.

The protocol is described in `PROTOCOL.md`. The temporary `server/` directory is a standalone
server that Viska Desktop's host mode replaces.

## License

GPL-3.0-or-later. See `LICENSE`. Third-party components (all Apache-2.0) are listed in
`NOTICE.md`.
