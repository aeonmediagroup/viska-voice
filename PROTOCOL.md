# Viska Voice protocol

The canonical protocol description now lives in the Viska Desktop repository
(`aeonmediagroup/viska`): `docs/HOST_PROTOCOL.md` (protocol v1, host mode).
It is a strict superset of the original v1 in this file's history: `GET /v1/models`, an optional
`model` in `start`, the error code `model_not_installed`, and optional `lang`/`proofread`
overrides in `end`.

Viska Voice 0.3.0 implements host protocol v1: `/health`, WS `/v1/dictate` (including the
`lang`/`proofread` overrides in `end` and `model_not_installed` handling) and `GET /v1/models`
for the connection test (404 from the old standalone server is tolerated). It does not yet send
`model` in `start`.

The temporary standalone server in `server/` still speaks the original v1 (no `/v1/models`,
no `model_not_installed`).
