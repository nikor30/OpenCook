# c3os – Lokales Steuerprotokoll über `/dev/ttyS2` (Clean-Room)

**Quelle:** statische Analyse (jadx) der eigenen Backup-APK `com.chunmi.multicooker3`
(`device/apks/`, gitignored). Reine **Verhaltens-/Formatdokumentation** – kein Herstellercode
übernommen. Belegt (observed) vs. noch am Gerät zu bestätigen (TODO: sniff) ist markiert.

> Kernaussage: Die Steuerung läuft **nicht** über miIO (das erklärt OpenCook E6/E7 – miIO
> `set`/Aktionen liefern code 0, bewirken nichts). Die Koch-App schreibt selbst serielle Frames
> an den MCU. Damit ist lokale Vollsteuerung (Waage, manuelles Kochen, Heizen, Messer) möglich.

## Physical Layer (observed)
- Device-Node: **`/dev/ttyS2`** (`SerialFactory.POWER_SERIAL`).
- **115200 Baud, 8N1** (`CVTESerial`/`jniSERIAL.init(…,115200,8,'n',1)`).
- Zwei austauschbare Backends: Open-Source `android-serialport-api` (`AndroidSerialImpl`) oder
  MediaTek-JNI (`CVTESerial`). Beide sind nur dumme open/read/write-Pipes – wir brauchen keinen
  ihrer nativen Code, die Logik steckt komplett in Java/dem Framing.

## Frame-Format (`PowerPack`, observed)
```
+-------+-------+--------+-----------------+--------------+-----------+
| start | index | method | length (u16 LE) | data[length] | crc (u16) |
| 0x5A  | 1 B   | 1 B    | 2 B little-end. | …            | 2 B big-e.|
+-------+-------+--------+-----------------+--------------+-----------+
```
- `start` = `0x5A` konstant.
- `index` = rollende Sequenznr. 1..254 (Wrap bei 255→0), vom Sender gesetzt.
- `method` = Opcode (Tabelle unten).
- `length` = **Länge nur der `data`**, u16 **little-endian**. Leerer Frame = 7 Bytes.
- `crc` = **CRC-16/CCITT** (XMODEM): Polynom `0x1021`, Init `0x0000`, MSB-first, über *alle*
  Bytes außer den letzten 2. **Byteordnung asymmetrisch** (am Gerät belegt, 2026-12-15):
  Host→MCU (Befehle) **big-endian** wie `PowerPack.toPack`/`CookProfile.toHexData`; MCU→Host
  (Antworten) **little-endian** wie `fromPack` (kein Bug – der Empfangspfad), belegt durch echte
  `STATUS_DATA`-Frames. Der MCU nahm unsere big-endian-Befehle an und antwortete, prüft eingehende
  CRC also locker.

MCU-Antwort: gleiches Frame-Format; Antwort-`data` bei `*_DATA`-Opcodes bzw. `SUCCESS`(0)/`FAIL`(1).
Leseseite liest in 32-Byte-Blöcken (`SerialPortClient`), Single-Thread-Queue, Dedup + Retry.

## Opcodes (`MethodCode`, observed)
| Opcode | Name | Zweck |
|-------:|------|-------|
| `0x20` | STATUS_SET  | Status-Abo/Poll (dedup, kein Retry) |
| `0x21` | STATUS_DATA | **Status-Telemetrie** (24-B-Payload, s.u.) |
| `0x22` | INFO_SET    | Geräteinfo abfragen (dedup) |
| `0x23` | INFO_DATA   | Geräteinfo-Antwort |
| `0x40` | IH_CONTROL_SET | Induktionsheizung steuern |
| `0x41` | TEST_MOTOR_CONTROL_SET | Motor (Test) |
| `0x42` | POT_LID_SET | Deckel/Topf |
| `0x43` | SCREEN_SET  | Display |
| `0x44` | LOW_POWER_SET | Energiesparen |
| `0x45` | SYNC_TIME_SET | Uhrzeit synchronisieren |
| `0x46`–`0x48` | UPGRADE_SET / RESET_SET / UPGRADE_MOTOR_SET | Firmware/Reset |
| `0x49` | TEST_FAN_CONTROL_SET | Lüfter (Codes 0..4) |
| `0x4A` | PROXIMITY_SET | Präsenz/Proximity |
| `0x80` | **START_COOK_SET** | Kochen starten (Payload = CookProfile) |
| `0x81` | PAUSE_COOK_SET | Pause |
| `0x82` | STOP_COOK_SET | Stopp |
| `0x83` | **CLEAR_WEIGHT_SET** | **Waage tarieren/nullen** |
| `0x84` | NEXT_COOK_SET | nächste Phase |
| `0x85` | PROCEED_COOK_SET | fortsetzen |
| `0x86` | **RUN_COOK_DURATION_SET** | Dauer live setzen |
| `0x87` | **RUN_COOK_TEMP_SET** | Temperatur live setzen |
| `0x88` | **RUN_COOK_SPEED_SET** | Geschwindigkeit live setzen |
| `0x89` | RUN_COOK_STRONG_SET | Turbo an |
| `0x8A` | STOP_COOK_STRONG_SET | Turbo aus |
| `0xE0`–`0xEB` | TEST_* | Werks-/Testmodus (nicht für Normalbetrieb) |

Payloads (aus dem Verhalten der App, clean-room nachgebaut in `protocol.py`):

| Befehl | Payload |
|---|---|
| `PAUSE` 0x81, `STOP` 0x82, `CLEAR_WEIGHT` 0x83, `NEXT` 0x84, `STRONG` 0x89, `STOP_STRONG` 0x8A | leer |
| `PROCEED` 0x85 | `[Dauer b0, b1, °C, Speed-Typ, |Speed|]` |
| `RUN_COOK_DURATION` 0x86 | `[b0, b1]` – Kodierung wie Phasendauer |
| `RUN_COOK_TEMP` 0x87 | `[°C]` |
| `RUN_COOK_SPEED` 0x88 | `[Speed-Typ, |Speed|]` (Typ 1 vorwärts, 2 rückwärts) |

Dauer-Kodierung: App schaltet erst ab 5 h auf das Stundenflag, `protocol.py` schon ab 128 min (unter 128 min identisch).

## STATUS_DATA (`0x21`) Payload – 24 Bytes (observed)
| Byte | Feld | Hinweis |
|-----:|------|---------|
| 0 | status | 0 standby, 1 cooking, 2 keep-warm, 3 pause, 6 sleep, 8 error, 9 check-cover, 10 strong/turbo, 11 finish |
| 1 | phase index | aktuelle Phase |
| 2 | IH status | Heizstatus |
| 3 | IH gear | Heizstufe |
| 4 | raw temp °C | Topfboden; App rundet auf 5er |
| 6 | motor status | live: 0 aus, 1 vorwärts, 2 rückwärts |
| 7 | (top open?) | live: blieb 1 bei offenem und geschlossenem Deckel – kein Deckelsensor |
| 8 | (pot present?) | live: blieb 1 ohne Topf – kein Topfsensor |
| 9 | screen angle | Display-Kippwinkel |
| 10 | power mode | |
| 11 | error code | 0..29 (s. `DeviceStatus.ERROR_*`), 254 = Port-Fehler |
| 12–13 | motor rpm | u16 little-endian |
| **14–15** | **Gewicht (g)** | u16 – **Live-Waage** |
| 16–19 | duration | u32 |
| 20–23 | time | u32 Unix-Sekunden |

## CookProfile (Payload von `START_COOK_SET 0x80`, observed)
Header (Bytes 0–27) + **15 Phasen × 12 Bytes** + CRC16 (big-endian) am Ende. Default-Blob: `CookProfile.DEF`.
- [0] Header = `0x07` (erzwungen)
- [3–6] Menü-/Rezept-ID (u32 big-endian)
- [8–9] Gesamtdauer, [10–11] max, [12–13] min — Kodierung: Bit7 des ersten Bytes = Stundenflag
  (gesetzt → `h=(b&0x7f)`, `min=b2`; sonst → `min=b`, `sec=b2`)
- [18] recipe type
- Pro Phase `i` (Basis `i*12`):
  | Offset | Feld |
  |-------:|------|
  | +28 | Gewicht/Zugabe (Bit7 = limit-speed-Flag) |
  | +29,+30 | Phasendauer (h:m / m:s wie oben) |
  | +31 | migration temp |
  | +32 | **Temperatur °C** |
  | +33 | power, +34 power cycle, +35 power rate |
  | +36 | **speed type** (0 stop, 1 vorwärts, **2 rückwärts**) |
  | +37 | **speed magnitude** (reverse = negativ interpretiert) |
  | +38 | motor cycle, +39 motor ratio |

→ **Rückwärtslauf** = speed type 2 (ehem. offene Frage). **Live-Gewicht** = Status 14–15 (ehem. offen).
**Lokaler Start** = `0x80` + CookProfile-Bytes (nicht der miIO-`recipe-command`-String).

## Safety (Pflicht im eigenen Treiber – NICHT aus Rezeptdaten überschreibbar)
Gemäß Projekt-Hartregeln beim Mappen ORF → Frames erzwingen: manuell max. 150 °C, Speed-Cap > 80 °C,
Präsenzbestätigung vor Heiz-/Messerschritten. Der MCU meldet Fehler (Byte 11) – diese respektieren.

## Live am Gerät belegt (2026-12-15, read-only)
- Über `/dev/ttyS2` (115200 8N1), Stock-App gestoppt, `STATUS_SET 0x20` → echte `STATUS_DATA 0x21`
  (24 B), dekodiert zu `standby, 25 °C, 0 g` – Frame-Format, Opcodes und Status-Layout bestätigt.
- RX-CRC ist little-endian (s. o.). Echtes Frame als Regressionstest in `test_c3os_serial.py`.

## Live-Tests 2026-12-15 (mit Präsenz des Nutzers)
- **TTY-Setup:** `/dev/ttyS2` muss komplett roh sein. toybox 0.8.0 `stty raw`/`-icrnl` ist fehlerhaft (lässt
  `icrnl`/`ixon` an bzw. setzt beim Negieren alle anderen iflag-Bits, z. B. `istrip`). Zuverlässig:
  `toybox stty -F /dev/ttyS2 0:0:18b2:0:0:0:0:0:0:0:1:0:0:0:0:0:0:0:0:0:0:0:0` (iflag/oflag/lflag 0,
  cflag 115200 8N1 CREAD CLOCAL). Mit `icrnl` wurden 0x0d-Bytes zu 0x0a → sporadische CRC-Fehler.
- **Waage:** Gewicht Bytes 14–15 bestätigt (250-g-Butter → 253 g; negativ nach Tara). `CLEAR_WEIGHT_SET`
  mit leerem Payload (wie die App) nullt – der erste Versuch wurde mit SUCCESS quittiert, aber ignoriert →
  nach Tara Gewicht prüfen und ggf. wiederholen.
- **Byte 7 ist NICHT der Deckelsensor** (blieb beim Öffnen/Schließen 1). Deckelzustand im Standby nicht lesbar.
- **Speed-Byte = Geräte-Stufe × 10** (App: manuell −100…+100 = Stufe −10,0…+10,0). Roh 1 dreht nicht; roh 20
  (Stufe 2,0) → 113 U/min. Treiber: OpenCook-20er-Stufe × 5.
- **START_COOK_SET:** MCU quittiert sofort, antwortet dann ~8–10 s **nicht** auf Status (Deckelverriegelung),
  danach `cooking`, `motor=1`. Mit nicht korrekt sitzendem Deckel: `status=8 error`, **errorcode 1 = Deckel**
  (MCU-eigene Verriegelungssperre, Motor läuft nicht). `STOP_COOK_SET` → standby.
- Während des Laufs ohne Heizen: `ih_status=1`, `ih_gear=0`, Temperatur unverändert (ih_status 1 ≠ Heizen).
- **Rückwärts** (speed type 2, roh −20) dreht sichtbar andersherum (Q3 live belegt).
- **Heizen** (40 °C, 90 s, roh 10 = Stufe 1,0, ~0,5 l Wasser): nach Start ~5 s `status=9 check_cover`
  (Verriegelung), dann `cooking`. 25 → 40 °C in ~35 s, danach Thermostat: `ih_gear` taktet 120/0 und hält 40 °C
  (roh 39–41). Stufe 1,0 → 50–54 U/min, Stufe 2,0 → 113 U/min. `duration` (Bytes 16–19) zählt die **verstrichenen**
  Sekunden hoch; am Ende `phase=8`, dann `finish` (11) → nach `STOP_COOK_SET` standby. Status-Antworten können
  in der Verriegelungsphase mehrere Sekunden ausbleiben → Leser muss das tolerieren.
- Fehlercodes (App `ErrorMessage`): 1 Deckel, 2 Topf fehlt, 3/4 Über-/Unterspannung, 5 Topfboden zu heiß,
  7 IGBT-Temp, 8 IGBT, 10 Topfboden-Sensor, 12 IH, 13/14 Deckelverriegelung links/rechts, 15 Flash,
  16–27 Motorregler (Strom/Spannung/Hall/Block/Temp/NTC/IGBT), 28 Schrittmotor, 29 Waage.

### Live-Session 2 (2026-12-15, Nutzer am Gerät, ~0,5 l Wasser)
- **Pause/Fortsetzen:** `PAUSE` → `status=3`, Motor aus in ~1,5 s, `duration` friert ein. `PROCEED` (Payload s. o.)
  → kurze Verriegelung (~3 s keine Antwort), dann `cooking`, `duration` läuft weiter.
- **Live-Änderung:** `RUN_COOK_SPEED` Stufe 1,0 → 2,0: 52 → 108 U/min in < 1 s. `RUN_COOK_DURATION` setzt die
  **neue Restdauer ab jetzt** (`duration` springt auf 0, Lauf endet nach genau dem neuen Wert mit `finish`).
- **Drehzahlkurve** (nicht linear): Stufe 1,0 ≈ 52, 2,0 ≈ 108, 5,0 ≈ 950, 9,0 ≈ 8 000, 10,0 ≈ 10 000 U/min.
- **Turbo = eigener Modus** (App-Modus 7): `RUN_COOK_STRONG` aus dem Standby → `check_cover` (~2,5 s) → `status=10
  strong`; **erst dann** `START_COOK` mit Profil roh 120 / 2 s → Stoß (MCU antwortet währenddessen ~3 s nicht,
  danach 6 500 U/min abklingend). Danach bleibt `strong` aktiv bis `STOP_COOK_STRONG` → standby. Ein START während
  `check_cover` wird verworfen; `STRONG` mitten in einem Lauf bewirkt keinen Stoß, `STOP_STRONG` beendet dann den Lauf.
- **Ohne Topf:** Start → `status=8`, **errorcode 2** (Topf), nichts dreht. **Byte 8 ist kein Topfsensor** (blieb 1);
  abgenommener Topf ist nur am Gewicht erkennbar (hier −2 429 g).

### Live-Session 3 (2026-12-15, Nutzer am Gerät, Wasser)
- **100 °C, Stufe 0,5 rückwärts** (~240 g Wasser): 80 °C nach 2:08, 95 °C nach 3:50, dann **höchste Anzeige 95 °C**,
  obwohl das Wasser kochte (−115 g in ~6 min). Ab ~5:15 taktet `ih_gear` 120/0 (~alle 20 s ein Puls). 45–47 U/min.
- **120 °C, ohne Rühren** (~800 g Wasser): 100 °C nach 6:15, danach bleibt `ih_gear` dauerhaft 120 (Ziel nie
  erreicht), Anzeige max. 100 °C, −40 g Dampf in 2 min. Mit Wasser heißt 120 °C also „Dauerkochen auf Vollgas“;
  >100 °C nur bei fast trockenem Topf/Öl – über ttyS2 nicht ohne stärkere Absicherung testen.
- **Mehrphasen-Profil** (30 s Stufe 2,0 / 30 s Stufe 0,5 rückwärts / 60 s 90 °C): MCU schaltet die Phasen selbst
  weiter (`phase` 0→1→2), `duration` startet je Phase bei 0. Stufe 2,0 ≈ 120 U/min. Nach der letzten Phase
  `status=11 finish`, Heizung aus; bleibt `finish`, bis `STOP_COOK` → standby. Kein automatisches Warmhalten.

- **Warmhalten live** (`start_keep_warm`, Header-Byte 7 = 0x01, 70 °C, Wasser ~65 °C): hält 70 °C, Heizung
  pulst nur gelegentlich (`ih_gear` 120 in ~14 % der Abfragen, mehrere Sekunden am Stück), Motor aus. Status bleibt
  aber **`1 cooking`**, nicht `2 keep_warm` – das Flag allein erzeugt keinen Warmhalte-Status. STOP → standby.

- **Motor-Sondermodi live** (kalt, Wasser im Topf, je 30 s, endet mit `finish`):
  - **Typ 3 Intervall**, Stufe 2,0, cycle 6 / ratio 4: Takt ~6 s, davon ~4 s an (≈116 U/min), ~2 s Stillstand.
  - **Typ 5 Kneten**, roh 45, cycle 6 / ratio 3: Takt ~6 s, davon ~3 s an (≈700 U/min), ~3 s Stillstand.
  - Hypothese aus beiden Läufen: **cycle = Periode in s, ratio = Einschaltdauer in s**. Einzelne Pulse laufen
    rückwärts (`motor=2`; Intervall: 3. Puls, Kneten: 5. Puls) – Muster noch nicht geklärt.

## Eingebaute Modi der Stock-App (statisch, aus den Default-Profilen der App abgeleitet)
Die App hat keine eigenen Befehle für Warmhalten, Reinigen oder Kneten: jeder Modus ist nur ein **CookProfile**
mit passenden Phasenwerten, gestartet per `START_COOK_SET` wie ein manueller Lauf. Werte (nur Verhalten, keine Blobs):

| Modus (App-ID) | Phasen | Header-Byte 7 |
|---|---|---|
| Manuell (1) | frei: Dauer/Temp/Stufe – entspricht `start_manual` | 0x81 |
| Warmhalten (17) | 60 min, **70 °C**, Motor aus, Leistung 120 (App: 60–80 °C, max. 12 h) | **0x01** |
| Vorreinigen (14) | 1:30 min, 60 °C, **speed type 3**, Betrag 60 (Stufe 6), motor cycle 6 / ratio 4 | 0x81 |
| Tiefenreinigung (15) | 5 min 105 °C ohne Motor → 3 min 37 °C, speed type 3, Stufe 6 | 0x81 |
| Teigreste entfernen (16) | 10 min 37 °C, type 3, Stufe 4 → 3 min 37 °C, type 3, Stufe 6 | 0x81 |
| Teig kneten (8) | 5 min, keine Heizung, **speed type 5**, Betrag 45, motor cycle 6 / ratio 3 | 0x81 |
| Schmoren (4) | 60 min 100 °C, rückwärts Betrag 5 (Stufe 0,5), motor cycle 60 / ratio 10 | 0x81 |
| Dampfgaren (3) | 30 min **110 °C**, Motor aus, motor cycle 250 / ratio 1 | 0x84 |

- **Neue speed types:** 3 = Intervall (vermutlich an/aus nach motor cycle/ratio, für Reinigung), 5 = Kneten.
  cycle = Periode in s, ratio = Einschaltdauer in s (live gemessen, siehe oben).
- **cycle/ratio gelten auch für die normalen Richtungen:** das Schmoren (Typ 2, 60/10) und ein Werksrezept (Typ 2,
  Betrag 10, 20/10) rühren damit stoßweise rückwärts.
- **Kneten in OpenCook weicht bewusst ab (2026-12-22):** Typ 5 dreht überwiegend vorwärts, also mit der Schneide in den
  Teig. OpenCook sendet Typ 2 (rückwärts) mit cycle 6 und je Teigsorte eigener Stufe und Einschaltdauer
  (`Dough` in `driver/Protocol.kt`). Am echten Gerät noch NICHT gelaufen: sollte der MCU cycle/ratio bei Typ 2 hier
  ignorieren, liefe der Motor durchgehend rückwärts.
- **Reinigen in OpenCook** = Typ 3 mit cycle 6 / ratio 4 wie das Original, aber mit den eigenen Grenzen: nach dem
  Auskochen (105 °C) nur Stufe 3 statt 6, weil das Wasser noch fast kocht.
- **Header-Byte 7** wird von keinem App-Setter angefasst, ist aber je Modus verschieden (0x01 Warmhalten, 0x84 Dampf,
  sonst 0x81). Hypothese: steuert Betriebsart (z. B. `status=2 keep_warm` statt `finish`). Unser Default sendet 0x81.
- Zusätzliche Phasenfelder `power`/`power cycle`/`power rate` (+33..+35) und `migration temp` (+31) sind je Modus
  gesetzt; unser Builder übernimmt die Default-Werte.

## Offene Punkte (brauchen aktuierende Live-Tests, mit Präsenz)
- Exakte Payloads der `RUN_COOK_*`-Setter. (`CLEAR_WEIGHT_SET`: leer, belegt.)
- Warmhalten funktioniert (hält Temperatur), meldet aber `status=1`; wann der MCU `status=2` meldet, ist offen. Speed types 3/5 live belegt (s. o.); Rückwärts-Pulsmuster offen. Temperaturen >100 °C (trocken/Öl) ungeprüft.

## Drehknopf (nicht über ttyS2)
Der Drehknopf ist ein eigenes Kernel-Eingabegerät, unabhängig vom MCU: `/dev/input/event3` „EncodeKey"
(am Gerät per `getevent -pl` belegt, 2026-12-15). Android liefert normale Tasten:

| Kernel | Android-Keycode | Bedeutung (laut `KnobManager` der App) |
|--------|-----------------|----------------------------------------|
| `KEY_F3` | 133 `KEYCODE_F3` | rechts drehen |
| `KEY_F4` | 134 `KEYCODE_F4` | links drehen |
| `KEY_F5` | 135 `KEYCODE_F5` | drücken (lang halten = Long-Press) |
| `KEY_WAKEUP` | – | weckt das Display |

In einer WebView kommen sie als `keydown` mit `key = "F3"/"F4"/"F5"` an. OpenCook behandelt sie in
`core/opencook/api/static/nav.js` (Fokus bewegen / aktivieren / Einstellmodus für Zahlenfelder).
