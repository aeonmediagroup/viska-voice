# Changelog

## Unreleased

- Add on-device dictation, local progressive transcription and opt-in server fallback.
- Add encrypted Ollama Cloud key storage and proofreading with raw-text recovery.
- A start guide on first launch: where speech becomes text (server or phone), the speech model or
  the server connection, transcribing while you speak, proofreading and the keyboard.
- Settings: "Speech to text" chooses server or phone, lists the speech models per language group
  with download, progress and delete, offers the automatic phone fallback and stores the Ollama
  Cloud key. The dictation panel offers "Transcribe on this phone" when the server fails.
- A verified model gets a stamp (size, mtime, hash), so the 175 MB file is not rehashed at every
  dictation start.
