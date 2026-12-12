# Changelog

## [0.9.2] - 2026-12-12

### Changed

- Viska Voice has a new orange icon and matching light and dark themes. Look for the five voice bars in Quick Settings and recording notifications.

## [0.9.1] - 2026-12-08

### Fixed

- **Fallback to the next server is more dependable.** The next server in the list now also
  takes over when the selected server accepts the connection but never answers "ready", when
  the start message cannot be sent, when it refuses the request as bad, when the recording is
  longer than it allows, and when it returns an empty transcript although the phone heard
  speech. Silence still gives an empty result without switching. A server without
  a token is skipped instead of stopping the dictation, and a missing token on the selected
  server is no longer an error when a fallback server is configured.

## [0.9.0] - 2026-11-26

### Added

- **Local network without Tailscale.** Pair with a Viska host on your own network by scanning
  its local-network QR code. The connection is encrypted, and the phone accepts only that
  host's own certificate (the pin in the pairing link); a changed certificate is refused with
  "This host's certificate has changed. Scan its QR code again." Servers without a pin work as
  before.
- **Fallback between servers.** With more than one server, the next one in the list is tried
  when the selected server does not answer (also mid-recording; the whole utterance is sent
  again). The selected server is always tried first, and the result says which server was used.
  It can be switched off in Settings.
- **Recent segments**, as in Viska on the computer: the latest dictations are kept encrypted on
  the phone (1–50, default 5, or off) and can be inserted at the cursor from the keyboard or
  copied from Settings.

### Fixed

- Pairing a new address no longer replaces the selected server by default; it is added next to
  the others. Re-pairing the same address still replaces it.
- A server added from an IP-address link is named after the whole address, not "192".

## [0.8.2] - 2026-11-17

### Fixed

- **The text is inserted where you dictate again, in every app.** Since 0.7.2, fields in web
  pages and in apps built with Jetpack Compose (browsers, Gmail and many chat apps) could not
  be identified, so the text went to the clipboard instead. Viska Voice now inserts at the
  cursor of the field you are in, as long as you are still in the app where you started; only
  in another app does the text go to the clipboard.

## [0.8.1] - 2026-11-14

Viska Voice now also works without a server: the phone turns speech into text itself.

### Added

- **On this phone.** Choose "On this phone" under Settings → Speech to text, download a speech
  model (KB-Whisper Small for Swedish, Whisper Small for English and other languages, or the
  faster Base models) and dictate without a server or internet connection.
- **The phone as a backup.** With a server, a downloaded model lets a recording become text when
  the server does not answer: "Transcribe on this phone" appears, or it happens automatically if
  you turn that on. A wrong token is never treated as a server failure.
- **Proofreading on the phone** with your own Ollama Cloud API key, stored encrypted on the phone
  only. If proofreading fails, the raw text is delivered with a notice.
- **A start guide** on first launch: where speech becomes text, the speech model or the server
  connection, transcribing while you speak, proofreading, the microphone and the keyboard.
- **Quick Settings tile.** Dictate from the Viska tile in any app; the text is copied so that you
  can paste it anywhere.
- **Reachable from any keyboard.** The globe key in other keyboards switches to Viska Voice.

### Changed

- **Transcribe while you speak is on by default**, with a server and on the phone, in the
  background. Only the last few seconds remain when you stop.
- **Less mobile data.** When the server supports it, audio is sent as Opus, about a tenth of the
  data of uncompressed audio, with the same transcription.

### Fixed

- The dictation dialog uses the width of the screen, so "Offline" is no longer broken into one
  letter per line.
- A half-typed server address can no longer be stored as `https://http`.
