# Endringslogg

Alle endringer i KileVNC. Versjonsnummer følger `MAJOR.MINOR.PATCH`.

## [0.1.2] – 2026-12-15

### Rettet
- Tastaturet spretter ikke lenger opp av seg selv når appen hentes fram igjen
- Tastaturet lukkes når du forlater fjernskjermen

## [0.1.1] – 2026-12-15

### Rettet
- Fysisk tastatur virker med en gang fjernskjermen åpnes, uten at du må trykke på skjermen først
- Fjernskjermen har navn for skjermlesere

## [0.1.0] – 2026-12-15

### Nytt
- Egen VNC-klient (RFB 3.3, 3.7 og 3.8) uten eksterne biblioteker
- Lagret liste over enheter. Passord krypteres med Android Keystore
- Flere skjermer samtidig i rutenett; trykk på en skjerm for å styre den
- Berøring eller styreplate, zoom, rulling og høyreklikk. Støtter også ekte mus og tastatur på nettbrett
- Tastatur med æøå, og knapper for Ctrl, Alt, Shift, Win, piltaster, F1–F12 og Ctrl+Alt+Del
- Innlogging med VNC-passord eller RSA-AES (kryptert, med kontroll av serverens nøkkel)
- Kobler til igjen automatisk ved brudd, og oppdager servere som har sluttet å svare
- Sparer batteri: 2 bilder/s i rutenettet, og bildestrømmen stopper når appen ikke vises

### Kjente begrensninger
- TLS/VeNCrypt, MS-Logon og RealVNCs egen innlogging støttes ikke ennå; slå på «VNC-passord» i serveren
- Utklippstavle, lyd og filoverføring er ikke med
