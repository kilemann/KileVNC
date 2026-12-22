# KileVNC

VNC-viewer for Android (Kotlin + Jetpack Compose) med egen RFB-klient. Windows-program kommer senere og skal bruke samme kjerne.

## Oppbygging
- `core/` – RFB-klienten: protokoll, innlogging, dekodere. Ren Kotlin uten Android, ingen avhengigheter.
- `app/` – Android-appen.
- `tools/integration/` – tester kjernen mot ekte TigerVNC- og x11vnc-servere på Linux: `tools/integration/run.sh`

## Bygging
GitHub Actions kjører enhetstester og bygger APK ved push til `main`, og lager en release når `appVersionName` i `app/build.gradle.kts` er ny. Oppdater også `appVersionCode` og `CHANGELOG.md`.

APK-en signeres med den faste nøkkelen `app/debug.keystore`. Egen nøkkel: legg inn secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` og eventuelt `KEY_ALIAS`.

## VNC-servere
| Server | Innlogging | Status |
|---|---|---|
| x11vnc | VNC-passord | Testet |
| TigerVNC | VNC-passord, RSA-AES | Testet |
| wayvnc (Raspberry Pi OS) | RSA-AES med Linux-bruker | Testet på Raspberry Pi 5 og 3B+ (bilde, styring og kryptering) |
| TightVNC, UltraVNC (Windows) | VNC-passord | Ikke testet |
| RealVNC Server | Krever innloggingen «VNC password» og kryptering slått av eller «prefer off» | Ikke testet |

Uten RSA-AES er trafikken ukryptert. Bruk VPN utenfor hjemmenettet, og åpne aldri port 5900 mot internett.

## Krav
Android 13 (API 33) eller nyere.
