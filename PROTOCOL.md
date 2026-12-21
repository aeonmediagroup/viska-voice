# Viska Voice protocol

The canonical protocol is the Viska host protocol, described in `docs/HOST_PROTOCOL.md` in the
Viska repository (`github.com/aeonmediagroup/viska`). It covers `/health`, the WebSocket
`/v1/dictate` and `GET /v1/models`. This file no longer describes the wire format; read the
canonical document for message shapes, error codes and limits.

Viska Voice implements the host protocol as a client. The matching server is Viska Server
(`github.com/aeonmediagroup/viska-server`).

## Extensions used by Viska Voice 0.9.2

| Extension | How Voice uses it | Where in the code |
|---|---|---|
| LAN pinning | The pairing link `viska-voice://pair?url=...&token=...` may carry `pin=cert-sha256:<base64url>`, the SHA-256 of the host's DER-encoded leaf certificate (43 characters, no padding). With a pin, Voice trusts exactly that certificate and no other (system CAs, host name and dates are not checked), and bypasses HTTP proxies. A link with an invalid pin is rejected. Servers without a pin use normal HTTPS. | `net/PairingLink.kt`, `net/PinnedTls.kt` |
| Opus | When the host lists `opus` in `features` of `/health` (Android 10 or later), `start` carries `"codec": "opus"` and the audio is sent as Ogg Opus in binary frames. Otherwise the audio is PCM16, 16 kHz, little endian. | `audio/AudioEncoder.kt`, `net/Protocol.kt` |
| Progressive results | `start` carries `"progressive": true` when the setting is on. If the host's `ready` answers `"progressive": true`, it may send `{"type":"partial","seq":N,"text":"..."}` while the user is still speaking. Voice ignores a `partial` whose `seq` is not newer than the last one. The final `result` is authoritative. | `net/Protocol.kt`, `session/DictationSession.kt` |
| Proofreading prompt | `start` carries `"prompt"`, the user's own proofreading instructions, trimmed, at most 16,000 characters. A blank prompt is not sent. A prompt longer than the host's `max_prompt_chars` in `/health` (4,000 when absent), or one that would make the message larger than 32,768 bytes, is left out. Voice asks `/health` before `start` only when the prompt is longer than 4,000 characters. Hosts that do not know the field ignore it and use their own prompt. | `net/Protocol.kt`, `net/HealthChecker.kt`, `session/DictationSession.kt` |
| Fallback chain | A client-side behaviour with no new message. When the selected server fails, Voice tries the next servers in the user's list, one attempt each. Failure means: no connection, no `ready`, `start` could not be sent, an error such as `bad_request` or `too_long`, or an empty transcript although speech was heard. The selected server is always first. A fallback server's features are unknown, so it gets plain PCM16 and no progressive mode, and the whole utterance is sent again. Can be turned off in Settings. | `session/DictationSession.kt`, `settings/ViskaPrefs.kt` |

Everything above is optional on the host side: Voice works against any host that implements the
base host protocol.
