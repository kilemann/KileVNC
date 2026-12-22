# Endringslogg

Alle endringer i KileVNC. Versjonsnummer følger `MAJOR.MINOR.PATCH`.

## [0.9.0] – 2026-12-22

### Nytt
- Oppdatering i appen, under (i). Appen sjekker også selv én gang i døgnet og viser det øverst i listen
- «Bytt til …» under «Mer»: gå rett til en annen maskin uten å gå via listen
- Sikkerhetskopi av maskinene med passord i en kryptert fil, under (i)
- Bildekvalitet under «Mer»: Skarp, Balansert eller Lav. Huskes for hver maskin

## [0.8.1] – 2026-12-22

### Nytt
- «Skjul appens musepeker» når du redigerer en maskin. For servere som tegner pekeren inn i bildet selv, f.eks. wayvnc på Raspberry Pi 3B+, der du ellers ser to

## [0.8.0] – 2026-12-21

### Nytt
- Statusprikk for hver maskin i listen: klar, feil passord, VNC-serveren kjører ikke, eller svarer ikke
- Sjekkes når listen åpnes og hvert 30. sekund, og med knappen øverst. Appen logger inn og ut igjen uten å hente bilde
- Maskiner med feil passord sjekkes bare med knappen, så serveren ikke stenger deg ute

### Rettet
- «Network is unreachable» vises ikke lenger som at maskinen avviser tilkoblingen

## [0.7.1] – 2026-12-17

### Endret
- Nettbrett har nå også bare fire knapper: «Mus», «Tastatur», «Lim inn» og «Mer». Esc, Ctrl, piltaster og resten vises sammen med tastaturet, eller når du velger «Vis taster» under «Mer». «Tilpass» ligger også der

## [0.7.0] – 2026-12-17

### Endret
- Ny verktøylinje med det som brukes mest først: «Mus», «Tastatur» og «Lim inn» er større og har tekst også på nettbrett
- «Lim inn» limer inn med ett trykk. Hold knappen inne for resten av utklippsvalgene
- «Mer» samler berøring/styreplate, pekerfart og «Koble fra». På telefon også «Tilpass» og «Vis taster»

### Nytt
- Ctrl og Shift på musepanelet. Trykk for å låse, eller hold inne mens du klikker
- Musepanelet blir lavere når tastaturet tar mesteparten av skjermen

## [0.6.2] – 2026-12-16

### Rettet
- «Lim inn» virker nå i LibreOffice og andre programmer som ikke kan hente utklippstavlen fra x11vnc. Mot x11vnc skriver appen teksten inn i stedet for å sende Ctrl+V. Har teksten flere linjer, spør den først

## [0.6.1] – 2026-12-16

### Nytt
- «Skriv inn som tastetrykk» under «Utklipp». Virker også der det ikke går an å lime inn, f.eks. på en innloggingsskjerm

### Rettet
- Lim inn fra telefonen til x11vnc virker nå med æøå, € og emoji. Før forsvant teksten i mange programmer

## [0.6.0] – 2026-12-16

### Nytt
- Glidebryter for pekerfart, fra 0,5 til 4 ganger. Trykk på «Styreplate» i verktøylinjen
- Raske sveip flytter pekeren lenger, mens rolige bevegelser er like presise som før

### Endret
- «Berøring»/«Styreplate» åpner en liten meny i stedet for å bytte med en gang

## [0.5.1] – 2026-12-16

### Rettet
- Knappene på musepanelet lyser opp mens de holdes nede

## [0.5.0] – 2026-12-16

### Nytt
- Flytende musepanel («Mus» i verktøylinjen) med venstre knapp, rullehjul og høyre knapp. Hold venstre knapp med én finger og dra på skjermen med en annen for å merke flere ting
- Låst Ctrl, Shift eller Alt gjelder også for museklikk, så du kan merke flere enkeltting

### Endret
- Musepanelet erstatter høyreklikk-knappen fra 0.4.0

## [0.4.0] – 2026-12-16

### Nytt
- Egen knapp for høyreklikk. Ved berøring blir neste trykk på skjermen et høyreklikk; på styreplate klikker den der pekeren står

## [0.3.0] – 2026-12-16

### Nytt
- Delt utklippstavle for tekst. Det du kopierer på maskinen du styrer, havner på telefonen (kan slås av)
- «Utklipp» i verktøylinjen: kopier, lim inn, lim inn i terminal, eller send uten å lime inn
- Alle tegn støttes når serveren gjør det

## [0.2.1] – 2026-12-16

### Endret
- Når tastaturet dekker noe av fjernskjermen, følger utsnittet teksten mens du skriver
- Tastaturknappen prøver igjen hvis Android ikke er klar til å åpne tastaturet

## [0.2.0] – 2026-12-16

### Endret
- Ny verktøylinje med tekst under symbolene. Spesialtastene har egen rad som vises med tastaturet eller med «Taster»
- Liggende telefon og nettbrett: alt på én lav linje, så skjermen får mest mulig plass
- Tilbakepilen er erstattet av «Koble fra», som spør først. Det gjør også tilbakebevegelsen i Android
- Fra rutenettet heter knappen «Oversikt» og kobler ikke fra
- Tastaturknappen både åpner og lukker tastaturet

### Rettet
- Fjernskjermen krymper ikke lenger når tastaturet åpnes. Størrelsen beholdes, og stedet du sist klikket holdes synlig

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
- Lyd og filoverføring er ikke med (utklippstavlen kom i 0.3.0)
