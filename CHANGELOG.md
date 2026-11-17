# Changelog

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
