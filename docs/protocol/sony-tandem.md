# Sony CMT-X5CDB – Fernsteuerung über Bluetooth („Tandem“, Clean-Room)

**Quelle:** statische Analyse (jadx) der eigenen Kopie von Sonys Android-App „Music Center“ 7.7.0
(`research/private/musiccenter/`, gitignored) und Mitschnitte am eigenen Gerät
(`research/private/sony-tandem/`). Reine Verhaltens- und Formatdokumentation, kein Herstellercode.
Treiber: `android/…/Tandem.kt` (Rahmen) und `Sony.kt` (Sitzung, Zustand, Befehle).

**Belegt** = am Gerät gesehen (2026-12-19). **Gelesen** = nur aus der App abgeleitet, am Gerät offen.

> Kernaussage: Die Anlage bietet selbst keinen Steuerdienst an (ihr SDP kennt nur A2DP, AVRCP, PnP).
> Sie **ruft an**: das Telefon – hier Bimbi – stellt einen RFCOMM-Dienst bereit, und die Anlage
> verbindet sich dorthin, sobald ihre Bluetooth-Verbindung steht. Deshalb schlug jeder Versuch fehl,
> die Anlage als Client anzuwählen (Stand 16.12.: „nur per IR“ – das war falsch).

## Verbindung (belegt)

- Bimbi: `listenUsingRfcommWithServiceRecord("com.sony.songpal.tandem", 91819D50-5D72-4478-A001-29EB2C763568)`.
- Die Anlage sucht diese UUID **nur beim Aufbau der Bluetooth-Verbindung** (SDP-Anfrage ~0,4 s nach
  „Connect Complete“, RFCOMM-SABM ~0,8 s danach). Steht die Verbindung schon, wenn der Dienst erst
  angemeldet wird, kommt nichts (3 min gewartet) – dann einmal Bluetooth neu verbinden.
- Voraussetzung ist Bimbis A2DP-Quellenrolle (`docs/bimbi-bluetooth.md`): ohne sie verbindet sich
  die Anlage gar nicht mit Bimbi.
- Die Steuerverbindung bleibt bestehen, wenn die Anlage auf DAB/CD/… wechselt. Sie schweigt, solange
  sich nichts ändert (kein Keep-alive).

## Rahmen (belegt)

```
0x3E | Typ | Folge | Länge (u32 BE) | Nutzdaten | Summe | 0x3C
```

- Summe = niederwertiges Byte der Summe von Typ bis Nutzdaten.
- Zwischen den Marken kommen `0x3C`, `0x3D`, `0x3E` nicht vor: sie werden als `0x3D` + (Byte & `0xEF`)
  gesendet, auch in der Summe. Empfang: nach `0x3D` das nächste Byte | `0x10`.
- Typ `0` = Daten (will Quittung), Typ `1` = Quittung (Länge 0).
- **Folge** ist ein Wechselbit je Richtung. Quittung auf Daten mit Folge *n* trägt `1 − n`. Der Sender
  beginnt bei 0 und übernimmt die Folge aus der Quittung. Ohne Quittung nach 750 ms wiederholt die
  App bis zu zehnmal. Wiederholt die Anlage einen Rahmen (gleiche Folge), wird er nur quittiert.

## Begrüßung (belegt)

1. Anlage: `00 vv vv mm n q1…qn` – Verbindungswunsch. `vv vv` = Protokollstand (`30 00`: alter Stand,
   alle Angaben hier gelten dafür), `mm` = Geräteklasse (`20`), dann *n* Quellen.
   CMT-X5CDB: `00 30 00 20 05 04 02 07 10 05` → CD `04`, USB `02`, DAB `07`, FM `10`, AUX `05`.
2. Bimbi: `10 02 01` (App im Vordergrund, Startseite), `01 hh mm ss` (Uhrzeit, BCD), `05 00 00 03`
   (liest nichts vor, Sprache Deutsch).
3. Anlage: ihre Fähigkeiten (`06` Klang, `07` Name/Version, `09` Tuner, `0A` USB, `0B` CD, `0C` System,
   `08` Verbindungsarten), dann `03` = fertig. Erst danach nimmt sie Befehle an.

Was sie meldet: Lautstärke nur schrittweise, 32 Stufen (0–31); kein Stummschalten; Klang
„ClearAudio+“ (an/aus), Equalizer mit 7 Vorgaben und 5 Bändern, „Wide Stereo“ (Normal/High);
Einschlaf-Uhr 10–90 min; Tuner FM und DAB je mit Suchlauf ±, Speicherplatz ±, Liste (20 Plätze);
CD und USB je mit Start/Pause, Titel ±, Ordner ±, Stopp, Liste.

## Befehle

Bimbi → Anlage, wenn nicht anders vermerkt. Mehrbyte-Zahlen big-endian.

### Lautstärke (belegt)

| Zweck | Nutzdaten |
|---|---|
| abfragen | `91 01` → `92 01 vv` |
| einen Schritt lauter / leiser | `93 01 01 01` / `93 01 00 01` |
| Anlage meldet Änderung (auch vom eigenen Drehknopf) | `94 01 vv` |

Die Anlage geht **immer genau einen Schritt**, egal welche Zahl im letzten Byte steht. Die absolute
Form `93 01 02 vv` wirkt wie ein Schritt leiser. `91 03` (stumm) bleibt ohne Antwort.

### Quelle

| Zweck | Nutzdaten | Stand |
|---|---|---|
| eigene Quelle wählen | `30 ii 01 qq 00` (`ii` = Platz der Quelle in der Liste aus der Begrüßung) | belegt (DAB, FM, CD, USB, AUX) |
| Anlage meldet Quelle | `31 qq` | belegt |
| Anlage wünscht Quelle | `32 qq` → Antwort `30 ii 01 qq 00` | gelesen |
| zurück zum Bluetooth-Ton | `30 ii 01 00 00` (Quelle `00` = „Ton des Telefons“) | belegt mit `ii` = Zahl der eigenen Quellen (hier `05`) |
| ausschalten | `30 00 00 0F 00` | belegt: Anlage trennt Bluetooth (Grund 0x13) und geht in Bereitschaft |
| aktuelle Quelle abfragen | gibt es beim alten Protokollstand nicht (`35 00` bleibt ohne Antwort) | belegt |

Einschalten kann die App nicht. Nach einer neuen Verbindung nennt die Anlage ihre Quelle nicht;
sie ist dann aus dem zu erraten, was sie meldet (`40`/`44` = Tuner, `A0` = CD, `50` = USB).

### Tuner

| Zweck | Nutzdaten | Stand |
|---|---|---|
| Speicherplatz + / − | `42 05` / `42 06` | belegt |
| Suchlauf + / − | `42 01` / `42 02` | Suchlauf + belegt (FM), − gelesen |
| Anlage: Zustand | `40 st bb 00 ff ff ee dd pp c1 c2 c3` – `bb` Band (`20` DAB, `00` FM), Frequenz `ffff`, Einheit `ee` (0 MHz, 1 kHz), `dd` Nachkommastellen, `pp` Speicherplatz, `c1–c3` DAB-Block („11D“) | DAB belegt |
| Anlage: Texte | `44 tt 02 ll text` – `tt` = `11` Sender, `10` Ensemble, `13` Lauftext | belegt |
| Anlage: nutzbare Tasten | `43 n k1…kn` | belegt |

Texte sind ASCII, mit Leerzeichen aufgefüllt, teils mit Null am Ende; Umlaute kommen als `_`.
Wo nichts da ist, schickt die Anlage die Worte „No Label“ / „No Information“.

### Senderliste (DAB und FM belegt)

```
→ E2 qq 01 00 01        Liste öffnen (qq: DAB 07; FM laut App 01)
← E0 qq 01 00           wird vorbereitet
← E0 qq 02 00           bereit
→ E3                    wie viele?
← E4 00 14              20 Plätze
→ E5 00 00 00 14        ab Platz 0, bis zu 20
← E6 ii ii 00 nn 21 02 ll name     je Platz ein Rahmen; leere Plätze heißen „No Preset“
→ E2 qq 00 00 00        Liste schließen
```

Sender spielen: Liste öffnen, auf „bereit“ warten, `E2 qq 10 ii ii`, schließen (belegt, DAB).
FM: Quelle `10`, 20 Plätze, Namen sind die Frequenz („93.70MHz“); ein leerer Platz liest sich als „87.50MHz“.
Sender auf einen Platz speichern: Liste öffnen, `E2 qq 11 ii ii` (belegt, DAB): legt den **laufenden** Sender auf Platz
`ii` + 1 und überschreibt, was dort lag. Die Anlage meldet `E1 02 ii ii` und danach `40 …` mit diesem Platz als
Speicherplatz. Löschen, Verschieben oder Umbenennen kennt das Protokoll nicht.

Plätze tauschen (belegt, DAB, ~10 s): Sender A spielen → auf einen freien Platz parken → Sender B spielen → auf A's
Platz speichern → geparkten Sender spielen → auf B's Platz speichern. Speichern geht sofort nach dem `40 00 …` des
gewählten Platzes, noch bevor der Ton steht. Die geparkte Kopie bleibt auf der Anlage stehen; die App zählt jeden Platz,
dessen Name weiter vorn schon vorkommt, wieder als frei.

Die Liste gibt die Anlage erst heraus, wenn der Tuner auf Sendung ist (`40 00 …`): direkt nach dem Quellenwechsel
gefragt, antwortet sie `E0 02 00 00` + `E1 01 00 00` und schließt.
Löschen, Verschieben oder Sortieren von Plätzen kennt die Android-App nicht.

### CD und USB (Quellenwechsel belegt, Tasten nur gelesen – beim Test lag keine CD und kein Stick ein)

| Zweck | CD | USB |
|---|---|---|
| Start / Pause / Stopp | `A2 07` / `A2 01` / `A2 06` | `52 07` / `52 01` / `52 06` |
| Titel vor / zurück | `A2 02` / `A2 03` | `52 02` / `52 03` |
| Anlage: Zustand (`00` spielt, `06` Pause, `09` Stopp, `A1` kein Medium) | `A0 st …` | `50 st …` |
| Anlage: Namen (`00` Titel, `01` Album, `02` Interpret) | `A1 tt 02 ll text` | `51 tt 02 ll text` |
| Anlage: neuer Titel | `A4` | `54` |

### Klang und Einschlaf-Uhr

| Zweck | Nutzdaten | Stand |
|---|---|---|
| ClearAudio+ lesen | `91 11 FF FF 00` → `92 11 FF FF 00 00 01 01 01 vv` | belegt |
| ClearAudio+ an / aus | `93 11 FF FF 01 01 01` / `… 00` | belegt |
| Equalizer-Vorgabe lesen | `91 10 1F FF 00` → `92 10 1x FF 00 …` (`x` = 0 R&B/Hip-Hop, 1 Rock, 2 Pop, 3 Classic, 4 Jazz, 5 Flat, 6 Custom) | belegt |
| Vorgabe wählen | `93 10 1x FF 00 00` | belegt |
| eigene Kurve lesen | `91 10 2F FF 00` → `92 10 20 FF 00 00 00 10 0A (Band, Stufe)×5`, Stufe 1–21 (11 = Mitte); `… 01` → 100, 330, 1000, 3300, 10000 Hz | belegt |
| eigene Kurve setzen | `93 10 20 FF 10 0A 01 s1 02 s2 03 s3 04 s4 05 s5` | belegt per Rücklesen; ohne `94`-Meldung |
| Wide Stereo lesen | `91 20 01 FF FF 00` → `92 20 01 0F FF …` (Normal) / `1F FF` (High) | belegt |
| Wide Stereo setzen | `93 20 01 0F FF 00 00` / `93 20 01 1F FF 00 00` | belegt; schaltet ClearAudio+ aus |
| Einschlaf-Uhr lesen | `F2 13 0F FF` → `F3 13 0x FF …` (`x` = 0 → 90 min … 8 → 10 min, 9 = aus) | belegt |
| Einschlaf-Uhr setzen | `F4 13 0x FF 00 00` | belegt (30 min und aus) |
| Anlage meldet Änderung | `94 tt 01 id id 00` bzw. `F5 13 …` – ohne Wert, danach neu lesen | belegt (`94 10`) |

Eigenheit beim Rücklesen der Kurve: Stufen unter der Mitte meldet die Anlage um 42 höher (gesetzt `0A` → gelesen `34`,
`01` → `2B`); Stufen ab 11 kommen unverändert zurück. Gelesen wird darum `((s − 11 + 21) mod 42) − 21`.

## Fallstrick Lautstärke (belegt, laut)

Bimbi hat kein „Absolute Volume“. Ohne Steuerverbindung stand die Anlage deshalb auf 31 von 31, und
Bimbi hat den Bluetooth-Ton digital leise gemacht. Wechselt die Anlage dann auf eine eigene Quelle,
spielt sie mit voller Lautstärke – am 19.12. beim ersten Umschalten auf DAB geschehen.
Der Treiber geht darum vor jedem Wechsel vom Bluetooth-Ton auf eine eigene Quelle erst auf Stufe 10
herunter (`Sony.QUIET`), und sobald jemand die Lautstärke über Bimbi stellt, sendet Bimbi mit vollem
Pegel und die Anlage regelt allein (`Radio.handOver`).

## Werkzeug zum Mitlesen

`research/private/sony-tandem/Bridge.java` (läuft per `app_process` als root auf Bimbi, reicht
RFCOMM an TCP 5400 durch) und `tandem.py` (quittiert, begrüßt, schickt Zeilen aus `cmd.txt`).
Vorher die OpenCook-App beenden, sonst melden zwei denselben Dienst an.

## Mit der App am Gerät (2026-12-19 nachmittags)

Alles oben als „belegt“ Markierte lief über `PUT /api/sony` der OpenCook-App, nicht mehr über das Testwerkzeug.

- Nach einem Bluetooth-Neustart auf Bimbi verbindet sich die Anlage selbst, wählt sich ein und ist nach ~8 s gelesen.
  Dabei springt sie auf den Bluetooth-Eingang.
- Aus der Bereitschaft weckt sie `BluetoothA2dp.connect` („Auf Sony abspielen“): nach ~6 s an, eingewählt, auf Bluetooth.
- Startet das Web-Radio, während die Anlage auf einer eigenen Quelle steht, schaltet die App sie auf Bluetooth zurück.
- Umlaute in DAB-Namen und -Texten schickt die Anlage selbst als `_` (`5F`), das ist kein Fehler beim Lesen.
- Der Drehknopf stellt die Lautstärke rastengenau: 10 Rasten in 1,9 s → genau 10 Stufen, 0,2 s nach der letzten Raste
  am Ziel, kein Überschwingen (ein Schritt pro Befehl, ~110 ms je Schritt).
- Mitlesen am Gerät: `adb logcat -s Sony:V` zeigt jede Nachricht in beide Richtungen.
