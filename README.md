<p align="center">
  <img src="docs/images/viska-voice-banner.png" width="820" alt="Viska Voice. Your voice, typed. Android.">
</p>

# Viska Voice

<img src="docs/images/viska-voice-phone.webp" width="240" align="right" alt="Viska Voice set to transcribe on the phone, with a Swedish and an English speech model">

Viska Voice is a voice input method for Android. It turns your speech into text on the phone
itself, or sends it over an encrypted connection to your own GPU host, either Viska Desktop in host
mode or Viska Server on an Ubuntu machine. The text (optionally proofread) is typed into whatever
field you are in.

Viska Voice is on its way to Google Play. Until then, install it from
[getviska.app/voice](https://getviska.app/voice/). It is the phone side of
[Viska](https://github.com/aeonmediagroup/viska), the private dictation app for Mac, Windows and
Linux.

## Speak freely

People speak differently when they know someone is listening. Viska Voice turns what you say into
text on your phone or on a computer you own, so your drafts and honest thoughts stay yours. No
account, no analytics, and no one else listening.

<p align="right"><em>To speak freely is free speech.</em></p>

## Quick start

There are two ways to use Viska Voice. They can be combined: the phone can transcribe by itself
and still use your host when it is reachable.

Both need Android 9 or later and a keyboard with a voice key, for example FUTO Keyboard (see
"FUTO Keyboard setup" below).

### On the phone only

No server is needed. The phone transcribes with a speech model that runs on the phone itself.

1. Download `viska-voice-<version>.apk` from getviska.app and check it against the published
   SHA-256 checksum (see "Verify the download"). The signing certificate fingerprint is listed
   there too.
2. Open the file on the phone and allow installing from that source when asked.
3. Open Viska Voice, allow the microphone, and enable it as an input method.
4. In the app, download a speech model. Nothing leaves the phone while it transcribes.

Optional: turn on proofreading with your own Ollama Cloud key (Settings). Then the text, never the
audio, is sent to Ollama Cloud.

### With your own GPU host

Audio is sent to a machine of yours, where a larger model transcribes it (and optionally proofreads
it) and the text is typed into the field you are in.

Requirements:

- A Viska host: Viska Desktop 0.7 or later with host mode turned on, or Viska Server 0.2 or later
  (getviska.app/server), on a machine with a good GPU (any machine works, but a GPU is much
  faster).
- A way to reach the host over HTTPS: Tailscale on both the phone and the host, or a host with its
  own HTTPS address (Viska Server can set one up with Let's Encrypt).

Install and pair:

1. Install the app as in steps 1 to 3 above.
2. In Viska Desktop, turn on host mode and show the pairing QR code. On Viska Server, run
   `sudo viska-server pair`.
3. In Viska Voice, tap "Scan QR code" (or copy the pairing link and tap "Paste link").
   Confirm the pairing and run "Test connection".

The server list starts empty; nothing is preconfigured. You can add more servers, for example one
at home and one at work, each with its own address and token, and tap the circle on a server card
to choose the one Viska Voice uses. If the selected server does not answer and automatic fallback
is on (it is by default), the next server in your list is tried.

## Privacy

- Audio goes only to Viska servers you have added yourself, your own Viska host or Viska Server,
  over an encrypted connection via Tailscale or HTTPS.
- If the selected server does not answer and automatic fallback is on, the next server in your
  list is tried.
- When the phone transcribes by itself, nothing leaves the phone, unless you turn on proofreading
  with your own Ollama Cloud key: then the text, never the audio, is sent to Ollama Cloud, which
  does not store it.
- There is no telemetry or analytics, and no accounts.
- Audio is held in memory only until it has become text. If the server cannot be reached or rejects
  the token and a speech model is on the phone, you can transcribe the recording there.
- Dictations are not saved on the phone unless you turn on "Keep after restart". The list of recent
  segments is otherwise kept in memory only.
- Server tokens and keys are stored only on this phone.

The app is in English and Swedish and follows the phone's language. It has a privacy note in Settings and an "About / Licenses" screen.

### Verify the download

Replace `<version>` with the version you downloaded.

```
sha256sum -c viska-voice-<version>.apk.sha256
apksigner verify --print-certs viska-voice-<version>.apk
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

Language: FUTO keeps its globe-key language private, so Viska Voice remembers the language you
used last. Every dictation starts in that language; tap the SV/EN chip in the panel to switch (also
while recording) and the choice is kept for next time. If a keyboard does report its language and
"Languages that follow the keyboard" is on, that wins. Settings, "Language": "Last used (recommended)",
Swedish, English or Auto.

## Background recording

Once a recording has started it keeps running when you tap elsewhere, when the keyboard is
hidden and when the screen turns off. A notification "Viska is recording – 00:42" with the actions
"Stop" and "Cancel" is shown while it runs ("Viska is transcribing…" while transcribing). Only Stop,
Cancel, the silence stop or the maximum length ends it. If the text field is still the active one
the text is typed there; otherwise it is copied to the clipboard (marked sensitive) with a
notification, so no text is lost. A phone call stops and transcribes the recording.

This needs the permissions Foreground service (microphone), Notifications (Android 13+; without
it the recording still works, but there is no notification with Stop/Cancel) and Wake lock (held
only while recording or transcribing, at most 11 minutes).

## Settings for length

- "Stop after silence": Off, 2, 3, 5, 10, 20 or 30 s (default 2 s).
- "Maximum dictation length": 1, 2, 5 or 10 min (default 10). The remaining time is shown in the
  panel and the notification during the last 30 seconds. At the limit the recording is stopped and
  transcribed like Stop. 10 minutes is the host's limit; the app stops at 599.5 s to stay below it.

## Custom proofreading prompt

Under "Custom proofreading prompt" you can write your own instructions for intuitive proofreading, up
to 16,000 characters. They are sent with every dictation and replace the host's prompt when the
host supports it (Viska Desktop 0.7.2 and Viska Server 0.2 or later). Leave the field empty to
use the host's own prompt. Older hosts ignore the field. A host that accepts shorter prompts than
yours (4,000 characters if it does not say) is not sent it and uses its own.

## Build from source

Requires JDK 17 and the Android SDK (set `sdk.dir` in `android/local.properties`).

```
cd android
./gradlew testDebugUnitTest lint assembleDebug
```

A signed release build (`assembleRelease`) needs `android/keystore/keystore.properties` pointing at
your own keystore; the keystore is not part of the repository. Without it the release APK is
unsigned.

The protocol is described in `PROTOCOL.md`, which points to the canonical host protocol and lists
the extensions Voice uses.

## License

GPL-3.0-or-later. See `LICENSE`. Third-party components (Apache-2.0, and MIT for whisper.cpp and ggml)
are listed in `NOTICE.md`.
