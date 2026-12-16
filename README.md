# OpenCook

Lokale, cloudfreie Steuerung des **Xiaomi Smart Cooking Robot** (EU, `chunmi.mfcp.c3os`): eine
eigene Oberfläche für den Bildschirm des Geräts, eigene Rezepte mit geführtem Koch-Modus,
Fernsteuerung und Live-Status in Home Assistant, Koch- und Reinigungsstatistik – alles in einem
Docker-Container im eigenen Netz.

> **Steuern nur mit Root.** Über das Netz (miIO) lässt sich das Gerät nur lesen. Steuern geht über
> die serielle Schnittstelle im Gerät ([Protokoll](docs/protocol/c3os-serial-ttyS2.md)) und braucht
> ein gerootetes Gerät mit einer Brücke zu `/dev/ttyS2`. Ohne Brücke zeigt OpenCook nur an.

<p>
  <img src="docs/screenshots/panel-home.png" alt="Standby mit Home-Assistant-Kacheln" width="32%" />
  <img src="docs/screenshots/panel-cook.png" alt="Kochen" width="32%" />
  <img src="docs/screenshots/panel-confirm.png" alt="Start aus der Ferne bestätigen" width="32%" />
</p>

## Funktionen

- **Oberfläche am Gerät:** Im Standby Uhr, Wetter, Waage und ausgewählte Home-Assistant-Kacheln
  (Licht schalten, Szenen starten, Sensoren, Timer, Kalender). Zum Kochen ein großes Drehrad für
  Zeit, Temperatur und Stufe, dazu Warmhalten, Kneten, Linkslauf und Tara. Bedienbar per Touch und
  mit dem Drehknopf des Geräts.
- **Präsenzregel:** Heizung und Messer starten nur, wenn jemand am Gerät steht. Ein Start vom Handy
  oder aus Home Assistant erscheint am Gerät als Anfrage und läuft erst nach Bestätigung dort.
  Stopp, Pause und Herunterstellen gehen von überall sofort.
- **Home Assistant:** Dienste zum Starten und Ändern, Knöpfe für Stopp, Pause, Fortsetzen und Tara,
  Sensoren für Status, Restzeit, Temperatur, Gewicht und Drehzahl, Nachrichten auf den Bildschirm
  des Geräts ([Anleitung](docs/ha/README.md)).
- **Eigene Rezepte:** Editor für Zutaten und Schritte (Maschine, Handgriff, Abwiegen, Warten),
  Import aus eingefügtem Text in Thermomix-Schreibweise oder von einer Rezept-URL (schema.org),
  Austausch als ORF-Datei (JSON).
- **Koch-Modus:** zeigt jeden Schritt groß an und schickt Maschinenschritte mit einem Druck ans
  Gerät. OpenCook erkennt am Gerätestatus, wann der Schritt läuft und fertig ist, und springt zum
  nächsten. Ohne serielle Brücke stellt man die angezeigten Werte am Display selbst ein.
- **Statistik:** Kochvorgänge, fertig gekochte Rezepte, gesamte Kochzeit, häufigste Rezepte,
  die letzten 30 Tage, Uhrzeiten und die letzten Vorgänge.
- **Reinigung:** eigene Auswertung der Reinigungsprogramme – wann zuletzt gereinigt, und wie oft
  seitdem gekocht wurde.
- **Einstellungen:** Geräteadresse, serielle Brücke, Home Assistant und dessen Kacheln direkt im
  Browser; Rohwerte auf der Seite `/live`.
- Dunkle Oberfläche, am Gerät (800 × 1280), am Handy und am Tablet nutzbar.

## Screenshots

| Statistik | Einstellungen | Handy |
| --- | --- | --- |
| <img src="docs/screenshots/stats.png" alt="Statistik" width="300" /> | <img src="docs/screenshots/settings.png" alt="Einstellungen" width="300" /> | <img src="docs/screenshots/panel-phone.png" alt="Standby am Handy" width="200" /> |

Alle Screenshots zeigen Beispieldaten aus `tools/demo.py` (Simulator und nachgestelltes Home
Assistant). Neu erzeugen mit `tools/screenshots.py` (Aufruf steht im Skript).

## Ausprobieren ohne Gerät

```bash
pip install -e "core[dev]"
python tools/demo.py          # http://127.0.0.1:8090/
```

Startet die ganze Oberfläche mit simuliertem Gerät und erfundenen Home-Assistant-Kacheln. Von
`127.0.0.1` aus gilt der Browser als Bildschirm des Geräts; über die Netzwerkadresse des Rechners
geöffnet ist er „aus der Ferne“, und Starts warten auf die Bestätigung.

## Schnellstart

Voraussetzungen: Docker mit Compose auf einem Rechner im selben Netz wie das Gerät (getestet auf
einem Raspberry Pi), dazu IP-Adresse und Token des Geräts.

```bash
git clone https://github.com/nikor30/OpenCook.git
cd OpenCook
docker compose up -d --build
```

Dann `http://<rechner>:8080` öffnen und unter **Einstellungen** IP-Adresse und Token eintragen.
Alternativ beide Werte vorab in eine `.env` schreiben (Vorlage: `.env.example`); im Browser
gespeicherte Einstellungen haben Vorrang.

**Token holen:** mit dem
[Xiaomi-cloud-tokens-extractor](https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor),
Server `de`. Der Token wird nur im Docker-Volume gespeichert (Datei nur für den Dienst lesbar) und
nie wieder über die API ausgegeben.

**Steuern (gerootetes Gerät):** eine TCP-Brücke zu `/dev/ttyS2` starten (Befehle in
[docs/protocol/c3os-serial-ttyS2.md](docs/protocol/c3os-serial-ttyS2.md)) und ihre Adresse unter
Einstellungen → Gerät → *Serielle Brücke* eintragen, z. B. `127.0.0.1:5200`. Die Oberfläche auf dem
Bildschirm des Geräts öffnen:

```bash
adb shell am start -n org.chromium.webview_shell/.WebViewBrowserActivity \
  -a android.intent.action.VIEW -d http://<rechner>:8080/
```

Als „am Gerät“ gilt, wer von der eingetragenen IP-Adresse des Geräts kommt (weitere Adressen:
Umgebungsvariable `OC_PANEL_HOSTS`, durch Kommas getrennt). Home Assistant für den
Standby-Bildschirm steht ebenfalls unter Einstellungen.

**Native App:** `android/` ist eine App für den Bildschirm des Geräts, die selbst über
`/dev/ttyS2` steuert – ohne Brücke und zum Kochen auch ohne Core
([ADR 0006](docs/adr/0006-native-app-on-the-cooker.md)). Stand: Starten, Nachstellen, Stoppen und
Tara sind am echten Gerät per Finger und Drehknopf gelaufen (2026-12-15); Wecker, Eier-Programm,
Musik und Türbild bisher nur gegen den Simulator – auf einem Gerät mit adb-Zugang und SELinux
„permissive“.

Im Koch-Sheet ist der Drehknopf das Einstellrad: Drehen ändert Zeit, Temperatur oder Stufe sofort,
Drücken wechselt zum nächsten Wert und danach zu „Start“.

Neben dem Kochen kann der Bildschirm, was man in der Küche sonst noch braucht:

- **Wecker** bis 2 Stunden, mit Voreinstellungen (Ei, Tee); er läutet, bis jemand „OK“ tippt oder
  den Knopf drückt, und übersteht einen Neustart der App.
- **Eier im Topf kochen:** Die App führt durch Wasser einfüllen (die Waage zählt mit), Garkorb und
  Start. Die Zeiten (11/13/15 min inkl. Aufheizen) sind Startwerte und noch nicht ausgekocht.
- **Waage** groß, mit „Auf 0 stellen“.
- **Radio:** zwölf Internet-Sender über den Lautsprecher des Geräts, der Drehknopf stellt die Lautstärke.
  Bricht der Strom ab, verbindet die App nach 5 s neu. Kachel und Radio-Seite zeigen den laufenden Titel
  mit Album-Cover (Suche im iTunes-Katalog, nur wenn Künstler und Titel eindeutig passen), sonst das
  Senderlogo. Die Logos lädt das Gerät einmal von den Seiten der Sender und behält sie; im Repo liegen keine.
- **Rezepte:** Die eigenen Rezepte des Cores als Karten mit Bild; antippen oder mit dem Knopf wählen,
  Zutaten und Schritte lesen (der Knopf blättert), „Kochen“ startet den Koch-Modus, der dann auf dem
  Standby Schritt für Schritt führt. Bilder lädt man im Rezept-Editor des Cores hoch (JPEG, PNG oder
  WebP bis 4 MB); sie liegen in der Datenbank des Cores, nicht im Repo.
- **Licht, Musik, Haustür** über den Core und Home Assistant: Kacheln für die gewählten Entitäten,
  Lautstärke und Titelwahl für einen `media_player`, und wenn es klingelt (`event` mit Geräteklasse
  `doorbell`), erscheint das Bild der gewählten Kamera – ein Standbild, das sich alle 2 s erneuert.
  Das Türbild liefert der Core nur an den Bildschirm des Geräts aus.
- **Ruhen und Aufwachen:** Nennt man dem Core Anwesenheitssensoren (`ha_wake` in `PUT /api/settings`
  oder `OC_HA_WAKE`, z. B. Bewegungsmelder der Küche), wird der Bildschirm dunkel, wenn zwei Minuten
  lang niemand da ist und nichts läuft, und wacht auf, sobald ein Sensor anspricht – oder bei
  Berührung, Drehknopf, Klingel, Wecker. Die Berührung, die aufweckt, löst sonst nichts aus. Ohne
  Sensoren oder ohne Antwort von Home Assistant bleibt der Bildschirm an.

Die Oberfläche ist warmes Glas vor dem Licht der Küche und folgt dem Tageslicht (Nacht, Dämmerung,
tiefe Sonne, heller Tag – aus Datum und Uhrzeit berechnet); das Licht wird kräftiger, wenn
der Topf heizt. Schrift: [Figtree](https://github.com/erikdkennedy/figtree) (SIL Open Font License,
Text unter `android/licenses/`).

| Standby (abends) | Kochen | Standby (tagsüber) |
| --- | --- | --- |
| <img src="docs/screenshots/app-home.png" alt="App: Standby am Abend" width="240" /> | <img src="docs/screenshots/app-cook.png" alt="App: Kochen" width="240" /> | <img src="docs/screenshots/app-day.png" alt="App: Standby am Tag" width="240" /> |

| Wecker | Eier kochen |
| --- | --- |
| <img src="docs/screenshots/app-timer.png" alt="App: Wecker" width="240" /> | <img src="docs/screenshots/app-eggs.png" alt="App: Eier kochen" width="240" /> |

```bash
cd android && ./gradlew assembleRelease          # braucht JDK 17+ und das Android-SDK (API 34)
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell cmd package compile -m speed -f io.github.nikor30.opencook   # vorab übersetzen
adb shell am force-stop com.chunmi.multicooker3  # die Hersteller-App liest dieselbe Schnittstelle
adb shell am start -n io.github.nikor30.opencook/.MainActivity \
  --es core http://<rechner>:8080                # optional: Kacheln und Rezepte vom Core
```

Die App bietet auf Port 8080 dieselbe API wie der Core; die Home-Assistant-Integration kann also
direkt auf das Gerät zeigen. Soll der Core mitlesen (Rezepte, Statistik), unter Einstellungen →
*Serielle Brücke* `http://<gerät>:8080` eintragen. Zurück zur Hersteller-App: Einstellungen →
*Original-App öffnen*. Soll das Gerät direkt in OpenCook starten:


```bash
adb shell pm enable io.github.nikor30.opencook/.Home
adb shell cmd package set-home-activity io.github.nikor30.opencook/.Home
# rückgängig:
adb shell pm disable io.github.nikor30.opencook/.Home
adb shell cmd package set-home-activity com.chunmi.multicooker3/.ui.main.MainActivity
```

Die Hersteller-App bleibt installiert und startet ihre Hintergrunddienste weiter; OpenCook beendet
sie beim Start, damit sie die Schnittstelle nicht mitliest. Ohne Gerät testen: `tools/simulator.py` starten,
`adb reverse tcp:5300 tcp:<port>` und die App mit `--es link tcp:127.0.0.1:5300` aufrufen.

Bluetooth: Die Firmware kennt nur die Rolle *A2DP-Empfänger*. Das Gerät kann also selbst als
Lautsprecher dienen, aber keinen Ton an einen anderen Lautsprecher (z. B. ein Küchenradio) senden.

**Hinweis:** Die Weboberfläche hat keine Anmeldung. Jeder im Netz kann den Status sehen, die
Einstellungen ändern, stoppen und einen Start anfragen – ausgeführt wird ein Start erst nach
Bestätigung am Gerät. Nicht ins Internet freigeben.

## Rezepte und Koch-Modus

Der Koch-Modus führt durch das Rezept. Mit serieller Brücke startet „Starten“ den Maschinenschritt
am Gerät (aus der Ferne: „Ans Gerät senden“, dann am Gerät bestätigen). Ohne Brücke stellst du die
angezeigten Werte im manuellen Modus am Display ein und drückst dort Start. In beiden Fällen sieht
OpenCook den Start, die Pause und das Ende und zeigt dann den nächsten Schritt. Werte außerhalb
der Gerätegrenzen (35–150 °C, über 80 °C höchstens Stufe 3 am Gerät) werden beim Speichern
angezeigt und blockieren das Kochen.

**Rezepte importieren:** Unter Rezepte → *Text einfügen* den Rezepttext (Titel, Zutaten,
Zubereitung) einfügen. Angaben wie `10 Min./100°C/Linkslauf/Stufe 1` werden zu Maschinenschritten:

| Thermomix | Bimbi |
| --- | --- |
| Stufe 1–10 (auch halbe Stufen) | Stufe 2–20 (verdoppelt; lineare Annahme, echtes Mapping noch offen) |
| Linkslauf | rückwärts |
| Sanftrührstufe | Stufe 1 |
| Varoma | 120 °C mit Dampfaufsatz – wird zum Prüfen markiert |
| Teig-Modus / Knetstufe, Turbo | Stufe 4 bzw. 20 – wird zum Prüfen markiert |

Das Ergebnis öffnet sich im Editor zum Prüfen, bevor es gespeichert wird.

**Von einer Webseite:** Unter Einstellungen → *Rezept von einer Webseite importieren* (oder Rezepte →
*Von Webseite*) eine Rezept-URL eingeben. OpenCook ruft genau diese eine Seite ab, liest die
eingebetteten schema.org-Rezeptdaten (JSON-LD) und wandelt sie wie beim Text-Import um. Dabei gilt:

- nur eine Seite pro Klick, nur Text, keine Bilder; nur für den privaten Gebrauch
- `robots.txt` wird beachtet, Adressen im lokalen Netz werden nicht abgerufen
- gesperrt sind Seiten, deren Nutzungsbedingungen automatisches Auslesen verbieten (Rezeptwelt,
  MixBuch, Cookidoo). Dort den Rezepttext kopieren und *Text einfügen* nutzen.

Mit dem Schalter **Testmodus** prüft OpenCook eine Adresse nur und zeigt jeden Schritt mit ✓ oder ✗
an (Sperrliste, Netz, robots.txt, Abruf, Rezeptdaten, Umwandlung) – praktisch, um herauszufinden,
welche Seiten sich importieren lassen.

Ein Beispielrezept liegt in [docs/examples](docs/examples/).

## Wie gezählt wird

Das Gerät meldet nur, *dass* es läuft und welches Rezept geladen ist. Ein Kochvorgang reicht
deshalb vom ersten Start bis 15 Minuten Ruhe oder bis ein anderes Rezept startet; mehrere Schritte
eines Rezepts zählen als ein Vorgang. Als Kochzeit zählt nur die Zeit mit laufender Maschine.
Reinigungsprogramme erkennt OpenCook am Namen („Reinigung“). Manuelle Läufe im Koch-Modus zählen
als das gekochte Rezept.

## Entwicklung

```bash
pip install -e "core[dev]"     # Python 3.12+
pre-commit install
pytest -q                      # Tests
pre-commit run --all-files     # ruff, mypy --strict, prettier, gitleaks
```

Oder im Devcontainer (`.devcontainer/`), der alles mitbringt. Projektregeln und Fahrplan:
[CLAUDE.md](CLAUDE.md) und [KICKSTART.md](KICKSTART.md), Architekturentscheidungen in
[docs/adr](docs/adr/).

| Pfad | Inhalt |
| --- | --- |
| `core/opencook/drivers/xiaomi_c3os/` | Read-only-Treiber (miIO, nur `get_properties`) |
| `core/opencook/history/` | Erkennung und Speicherung der Kochvorgänge, Statistik |
| `core/opencook/recipes/` | Rezeptformat ORF, Speicherung, Gerätegrenzen |
| `core/opencook/runner/` | Ablauf des Koch-Modus |
| `core/opencook/converters/` | Import aus Thermomix-Text und schema.org (URL-Import) |
| `schemas/orf-v1.json` | JSON-Schema des Rezeptformats (generiert) |
| `core/opencook/api/` | FastAPI-App und Weboberfläche |
| `custom_components/opencook/` | Home-Assistant-Integration |
| `docs/protocol/` | Was über das Geräteprotokoll bekannt ist |
| `tools/` | Property-Logger und Screenshot-Skript |

## Rechtliches

Ein Hobbyprojekt zur Interoperabilität mit dem eigenen Gerät; nicht mit Xiaomi verbunden. Das
Repository enthält keine Inhalte, Firmware oder App-Bestandteile von Xiaomi. Lizenz:
[Apache 2.0](LICENSE).
