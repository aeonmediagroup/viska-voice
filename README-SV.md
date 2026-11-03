# Viska Voice

Viska Voice är ett röstinmatningsverktyg (IME) för Android. Det spelar in ditt tal och skickar det
över en krypterad anslutning till din egen GPU-värd, antingen Viska Desktop i värdläge eller Viska
Server på en Ubuntu-maskin. Där transkriberas det (och språkgranskas om du vill) och skrivs in i
det fält du står i.

## Krav

- En Viska-värd: Viska Desktop 0.7 eller senare med värdläge påslaget, eller Viska Server 0.2
  eller senare (getviska.app/server), på en dator med ett bra grafikkort (det fungerar på vilken
  dator som helst, men är mycket snabbare med GPU).
- Ett sätt att nå värden över HTTPS: Tailscale på både telefonen och värden, eller en värd med en
  egen HTTPS-adress (Viska Server kan ordna en med Let's Encrypt).
- Android 9 eller senare.
- Ett tangentbord med röstknapp, till exempel FUTO Keyboard.

## Integritet

- Ljudet går bara till den server du har valt, din egen värd, via Tailscale eller HTTPS.
- Ingen molntjänst, ingen telemetri, ingen statistik, inga konton.
- Varje servers token sparas lokalt på telefonen, i appens privata lagring.

Appen har en integritetstext i Inställningar och en skärm "Om appen / Licenser".

## Installera och parkoppla

1. Ladda ner `viska-voice-<version>.apk` från getviska.app och kontrollera den mot den publicerade
   SHA-256-summan. Signeringscertifikatets fingeravtryck står nedan.
2. Öppna filen på telefonen och tillåt installation från källan när du blir tillfrågad.
3. Öppna Viska Voice, ge mikrofontillstånd och aktivera appen som inmatningsmetod.
4. Slå på värdläget i Viska Desktop och visa parkopplings-QR-koden. På Viska Server kör du
   `sudo viska-server pair`.
5. Tryck "Skanna QR-kod" i Viska Voice (eller kopiera parkopplingslänken och tryck "Klistra in
   länk"). Bekräfta parkopplingen och kör "Testa anslutning".

Serverlistan är tom från början; inget är förkonfigurerat. Du kan lägga till fler servrar, till
exempel en hemma och en på jobbet, var och en med egen adress och token, och trycka på cirkeln på
ett serverkort för att välja den som Viska Voice använder.

### Kontrollera nedladdningen

```
sha256sum -c viska-voice-0.7.0.apk.sha256
apksigner verify --print-certs viska-voice-0.7.0.apk
```

Signeringscertifikatets SHA-256-fingeravtryck:

```
B9:CD:92:B0:92:98:9E:2A:04:3F:6B:06:46:10:7B:69:0C:47:B9:EC:A0:E6:0D:87:B3:5A:AF:A9:FB:FF:C3:EA
```

## Inställning i FUTO Keyboard

1. FUTO Keyboard, Inställningar, Röstinmatning: slå på "Disable built-in voice input".
2. Stäng av andra röstinmatningar (t.ex. FUTO Voice Input) under System, Tangentbord,
   Skärmtangentbord. FUTO väljer den första röstmetoden den hittar.
3. Tryck på mikrofonknappen i FUTO för att starta Viska Voice.

Språk: FUTO håller språket från jordglobsknappen för sig själv, så Viska Voice kommer ihåg vilket
språk du använde sist. Varje diktering börjar på det språket; tryck på SV/EN-knappen i panelen för
att byta (även under inspelning) så sparas valet till nästa gång. Om ett tangentbord uppger sitt
språk och "Följ tangentbordets språk" är på gäller det i stället. Inställningar, "Språk":
"Senast använda" (rekommenderas), Svenska, Engelska eller Auto.

## Inspelning i bakgrunden

När en inspelning väl har startat fortsätter den när du trycker någon annanstans, när tangentbordet
göms och när skärmen släcks. Medan den pågår visas en notis "Viska spelar in – 00:42" med knapparna
"Stoppa" och "Avbryt" ("Viska tolkar…" medan den tolkas). Bara Stoppa, Avbryt, tystnadsstoppet
eller maxlängden avslutar den. Är textfältet fortfarande det aktiva skrivs texten dit; annars
kopieras den till urklipp (markerad som känslig) med en notis, så ingen text går förlorad. Ett
telefonsamtal stoppar och tolkar inspelningen.

Detta kräver behörigheterna Förgrundstjänst (mikrofon), Notiser (Android 13+; utan den fungerar
inspelningen men det finns ingen notis med Stoppa/Avbryt) och Wake lock (hålls bara under inspelning
och tolkning, högst 11 minuter).

## Inställningar för längd

- "Stoppa efter tystnad": Av, 2, 3, 5, 10, 20 eller 30 s (standard 2 s).
- "Maxlängd för en diktering": 1, 2, 5 eller 10 min (standard 10). Återstående tid visas i panelen
  och i notisen under de sista 30 sekunderna. När tiden är slut stoppas och tolkas inspelningen som
  vid Stoppa. 10 minuter är värdens gräns; appen stoppar vid 599,5 s för att hålla sig under den.

## Egen korrekturprompt

Under "Egen korrekturprompt" kan du skriva egna instruktioner för den intuitiva
korrekturläsningen, högst 4 000 tecken. De skickas med varje diktering och ersätter värdens
prompt när värden stöder det (Viska Desktop 0.7.2 och Viska Server 0.2 eller senare). Lämnar du
fältet tomt används värdens egen prompt. Äldre värdar ignorerar fältet.

## Bygg från källkod

Kräver JDK 17 och Android SDK (sätt `sdk.dir` i `android/local.properties`).

```
cd android
./gradlew testDebugUnitTest lint assembleDebug
```

En signerad release (`assembleRelease`) kräver `android/keystore/keystore.properties` som pekar på
din egen nyckelfil; nyckeln ingår inte i repot. Utan den blir release-APK:n osignerad.

Protokollet beskrivs i `PROTOCOL.md`. Katalogen `server/` är en tillfällig fristående server som
värdläget i Viska Desktop ersätter. Detaljerad installationsguide: `android/INSTALLATION-SV.md`.

## Licens

GPL-3.0-or-later. Se `LICENSE`. Tredjepartskomponenter (alla Apache-2.0) finns i `NOTICE.md`.
