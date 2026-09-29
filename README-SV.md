# Viska Voice

Diktering i FUTO Keyboard med KB-Whisper Large på RTX 5090 via Tailscale, med valfri intuitiv korrektur (DeepSeek V4.1 Flash via Ollama Cloud).

- `server/`: viska-remote, en FastAPI-tjänst som kör på GPU-datorn. Se `server/README-SV.md`.
- `android/`: Viska Voice, ett röst-IME som FUTO:s mikrofonknapp växlar till. Se `android/INSTALLATION-SV.md`.
- `PROTOCOL.md`: kontraktet mellan dem.

## Snabbstart
1. På 5090-datorn: kopiera `server/` dit och kör `sudo ./deploy/install.sh`. Anteckna URL och token.
   Kräver att HTTPS-certifikat är påslagna i Tailscale-admin (DNS → HTTPS Certificates).
2. På telefonen: installera `dist/viska-voice-0.1.0.apk`, ge mikrofontillstånd, aktivera Viska Voice
   som inmatningsmetod, ange URL och token och tryck på "Testa anslutning".
3. I FUTO Keyboard: Röstinmatning → slå på "Disable built-in voice input". Stäng av andra röst-IME:er.

## Relaterade repon
| Del | Mapp | GitLab |
|---|---|---|
| Webbplats getviska.app | `../website` | `getviska.app` |
| Viska Desktop | `../desktop` | `aeonmediagroup/viska` |
| Viska Voice (detta repo) | `../voice` | `aeonmediagroup/viska-voice` |
| Viska Brev | `../brev` | `aeonmediagroup/viska-brev` |

`server/` ersätts av värdläget i Viska Desktop (`viska --host`) och tas bort när det är verifierat.
