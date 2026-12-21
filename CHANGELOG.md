# Changelog

## [Unreleased]

### Fixed

- **0.9.5:** Recording keeps going when you leave the keyboard or the screen turns off. Android could
  refuse the background recording because it was requested just before the keyboard was on the
  screen, and Viska Voice then stayed with a recording that ended with the keyboard.

### Changed

- **0.9.5:** DeepSeek V4.1 Flash 1214 is the default model for proofreading on the phone with
  Ollama Cloud.
- **0.9.4:** New standard prompts for proofreading on the phone; a saved copy of an earlier
  standard prompt is cleared.
- **0.9.4:** Recent segments are kept in memory only. Turn on the new "Keep after restart" setting
  to also save them, encrypted, on the phone; without it the file saved by an earlier version is
  deleted.
- **0.9.4:** Your own proofreading prompt can be up to 16,000 characters. A server that accepts
  less is not sent it and uses its own prompt.
- **0.9.4:** If the server rejects the token and there is a speech model on the phone, the
  recording is kept and you can transcribe it there, as when the server does not answer.
- **0.9.4:** Parentheses you dictate are kept by on-device transcription, and audio is dropped as
  soon as nothing can use it.

- The app now targets Android 16 (API 36) and is built with Android Gradle Plugin 8.11.1, as Google
  Play requires for new apps. Screens draw edge-to-edge with proper system-bar insets, and the
  native speech library is 16 KB page-size aligned.
- `bundleRelease` builds a signed Android App Bundle for Google Play. That "play" channel hides
  the website update check, because Play apps are updated through Play only (override with
  `-PviskaChannel=direct|play`).
- Removed the unused `ACCESS_NETWORK_STATE` permission.
- The keyboard no longer records in password fields (text, visible, web and numeric passwords).
  It shows "Viska Voice does not dictate into password fields." and Cancel returns to the previous
  keyboard.
- Settings and About now link to the privacy policy (https://getviska.app/privacy/) and to the
  source code (https://github.com/aeonmediagroup/viska-voice).

- The privacy text (Settings, About / Licenses, README) now states what really happens: audio goes
  only to Viska servers you added, the next server is tried when automatic fallback is on, and
  with your own Ollama Cloud key for proofreading on the phone only the text is sent.
- README: two quick starts, "On the phone only" and "With your own GPU host". The checksum
  example no longer names a version.
- Phone proofreading with Ollama Cloud now defaults to `kimi-k3`. A saved value that is exactly the
  old default (`deepseek-v4.1-flash:1017` or `deepseek-v4.1-flash`) is moved to it; your own
  choice is left alone.
- `PROTOCOL.md` now points to the canonical host protocol (`docs/HOST_PROTOCOL.md` in the Viska
  repository) and lists the protocol extensions Voice uses.

### Fixed

- Inserting an earlier segment from the keyboard checks that the text was accepted. If it was not,
  the segment is copied to the clipboard with the same notice as a dictation that could not be
  inserted, and the edit batch is always closed.

### Added

- The full MIT license text of whisper.cpp and ggml is bundled in the app
  (`assets/licenses/whisper.cpp.txt`), shown under About / Licenses and added to `NOTICE.md`.

### Removed

- The old standalone server `server/` (viska-remote). It is replaced by Viska Server
  (`github.com/aeonmediagroup/viska-server`); the code stays in the git history. If you have
  viska-remote installed, migrate with Viska Server's installer.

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
