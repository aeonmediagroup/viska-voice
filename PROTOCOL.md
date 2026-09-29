# Viska Voice protocol v1

Transport: HTTPS/WSS via `tailscale serve` → `http://127.0.0.1:8765`.
Auth: every request needs `Authorization: Bearer <VISKA_REMOTE_TOKEN>`. Missing or wrong token → HTTP 401 (for WS: reject upgrade with 401 / close 4401).

## GET /health
200 `{"status":"ok","model":"kb-whisper-large","device":"cuda","compute_type":"int8_float16","ready":true,"proofread":true,"version":"0.1.0"}`
`ready=false` while loading/warming up. `proofread=false` if no OLLAMA_API_KEY. /health is the only endpoint that requires no token (it leaks no data), so the app can measure RTT before sending audio.

## WS /v1/dictate
1. Client → text: `{"type":"start","lang":"sv","proofread":"off"|"intuitive","sample_rate":16000}`
2. Client → binary frames: PCM16 little-endian mono 16 kHz, any size (app sends 100 ms = 3200 bytes). Frames may arrive before the server replies to start.
3. Client → text `{"type":"end"}` or `{"type":"end","proofread":"off"|"intuitive","lang":"sv"|"en"|...}` (transcribe; an optional `proofread` in end OVERRIDES the value from start, so the user can flip Rå/Intuitiv while speaking; an optional `lang` in end likewise OVERRIDES the `lang` from start, so the user can switch language while speaking; both keys are optional) or `{"type":"cancel"}` (drop audio, server closes 1000).
4. Server → text, exactly one of:
   - `{"type":"result","raw":"...","text":"...","proofread_applied":true|false,"warning":null|"proofread_failed"|"proofread_timeout"|"proofread_unavailable","audio_ms":1234,"timings":{"asr_ms":210,"proof_ms":640,"total_ms":870}}`
     `text` == `raw` when proofread is off or failed.
   - `{"type":"error","code":"bad_request"|"empty_audio"|"too_long"|"not_ready"|"internal","message":"..."}`
   Then the server closes with 1000.
Server also sends `{"type":"ready"}` right after accepting a valid start (informational; client must not wait for it before streaming).
Limits: max 10 min audio (too_long), <0.3 s audio → result with empty raw/text (not error). Idle timeout 30 s without frames → error then close.

## POST /v1/audio/transcriptions (OpenAI-compatible)
multipart: `file` (any ffmpeg-decodable audio), `model` (ignored), `language` (default sv), `response_format` json|text, extra field `proofread` = off|intuitive.
Response json: `{"text":"..."}` (plus `raw` when proofread applied).

## Privacy
Server never logs audio or text — only durations, byte counts, timings.

## Language
`lang` may be `"auto"` (or omitted/null) → server lets Whisper detect language.
