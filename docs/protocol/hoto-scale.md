# HOTO Smart Kitchen Scale (QWCFC001) per Bluetooth LE

Küchenwaage mit 1–3000 g, Xiaomi-Modell `hoto.k_scale.qwcfc`. Stand 2026-12-20, umgesetzt in
`android/…/Hoto.kt`. Das Verfahren ist aus zwei öffentlichen Projekten bekannt
([osnwt/ha-hoto-scale-integration](https://github.com/osnwt/ha-hoto-scale-integration), MIT;
[pedroct/hoto-xiaomi-balanca](https://github.com/pedroct/hoto-xiaomi-balanca), ohne Lizenz → nur die Fakten, kein Code).

## Voraussetzung

Die Waage sendet kein Gewicht in ihren Funkmeldungen, man muss sich verbinden und anmelden. Dafür braucht es den
**12-Byte-Token** (24 Hex) aus der Xiaomi-Cloud, nicht den 16-Byte-„BLE KEY“. Er wechselt, wenn die Waage in Mi Home neu
gekoppelt wird. Einrichten (Token steht in `research/private/`, nie committen):

    adb shell am start -n io.github.nikor30.opencook/.MainActivity --es hoto_mac <MAC> --es hoto_token <TOKEN>

## Anmeldung (Dienst `fe95`)

`0010` = Steuerung, `0019` = Schlüsseltausch, beide „write without response“ + „notify“. A = wir, W = Waage.

| Wer | Wo | Bytes |
|---|---|---|
| A | 0010 | `24 00 00 00` |
| A | 0019 | `00 00 00 0b 01 00`, W: `00 00 01 01`, A: `01 00` + 16 Zufallsbytes, W: `00 00 01 00` |
| W | 0019 | `00 00 .. .. <Teile LE>`, A: `00 00 01 01`, W: Teile `<Nr. LE>` + max. 18 Byte, A: `00 00 01 00` – erst 16 Zufallsbytes, dann 32 Byte Beweis |
| A | 0019 | `00 00 00 0a 02 00`, dann unser Beweis in zwei Teilen wie oben |
| W | 0010 | `21 00 00 00` angemeldet, `23 00 00 00` abgelehnt |

Schlüssel: HKDF-SHA256(Token, Salt = Zufall A + Zufall W, Info `mible-login-info`, 40 Byte) = Schlüssel W (16), Schlüssel A
(16), IV W (4), IV A (4). Beweis W = HMAC-SHA256(Schlüssel W, Zufall W + A), Beweis A = HMAC-SHA256(Schlüssel A, Zufall A + W).

## Daten

Schreiben `00000101-0065-6c62-2e74-6f696d2e696d`, Melden `00000102-…`. Paket = Zähler (2 Byte LE) + AES-CCM mit 4-Byte-Tag,
Nonce = IV + `00000000` + Zähler + `0000`. Der Zähler zählt je Richtung und beginnt bei jeder Verbindung mit 0.

Inhalt: `55 aa <01 Waage | 00 wir> <Art> <Länge> <Daten> <Summe> fe`

| Art | Bedeutung |
|---|---|
| `07` / `08` | Gewicht in Bewegung / ruhig: Zehntelgramm (2 Byte LE) + Merkmale (Bit `10` = negativ) |
| `05` | auf 0 stellen (wir: `55 aa 00 05 01 00 05 fe`), die Waage bestätigt mit `55 aa 01 05 00 05 fe` |
| `04` | Einheit der Anzeige (0 g, 1 ml, 2 oz, 3 lb:oz); das Gewicht bleibt in Gramm (laut Quelle). Anfrage `55 aa 00 04 01 00 04 fe`: Xiaomis App schickt sie regelmäßig (laut pedroct) |
| `09` | Wert `01`, live gesehen am 2026-12-20, meist ~2 s nach einer Nullstellung; Bedeutung offen |
| `02` | kommt etwa jede Sekunde, Bedeutung offen |

Mehr Befehle als `04` und `05` nennt keine Quelle. Unbekannte Arten nicht durchprobieren: eine könnte die Waage neu eichen.

## Bedienung und Grenzen (Anleitung V1.0, 2021)

- Knopf drücken = ein (3 s Countdown, danach 0,0 g) bzw. auf 0 stellen; 3 s halten = aus; drehen = Einheit.
- **180 s ohne Aktion → sie schaltet sich ab**, einstellbar ist das nicht. Bricht die Verbindung ab, geht auch Bluetooth nach 180 s aus.
- Beim Einschalten stellt sie sich immer auf 0, egal was darauf steht. Einen Befehl, der ihr einen Wert vorgibt, kennt keine Quelle →
  OpenCook rechnet den alten Wert selbst dazu (`Weighing.carry`), die Anzeige der Waage zeigt weiter ab 0.
- 1–3000 g, Genauigkeit 0,1–0,5 g, 3 × AAA, Bluetooth etwa 8 m.
- Mi Home bietet dazu: Filterkaffee (Verhältnis, Zeit, Zufluss), gespeicherte Wägungen mit Namen, Rezepte daraus.

## Wie schnell die Verbindung steht (2026-12-20)

- `connectGatt(autoConnect = true)`: Android lauscht im Hintergrund laut Quelltext nur 30 ms je 1,28 s (2 %); das Verbinden
  dauerte nach dem Einschalten lange. `autoConnect = false`: 30 ms je 60 ms (50 %, im HCI-Mitschnitt auf Bimbi gesehen:
  `LE Extended Create Connection`, Intervall `0x60`, Fenster `0x30`), bricht nach 30 s mit Status 133 ab → nach 1 s neu.
- Die App sucht schnell, solange Bimbis Bildschirm wach ist (`Hoto.near = !asleep`), sonst sparsam. 45 s gemessen, während das
  Radio über das Sony lief: 0 verlorene Tonpakete, 0 von 225 Pings verloren.
- Verbinden bis angemeldet: ~3 s (Dienste lesen 0,7 s, Anmeldung ~2,3 s). Die Seite geht schon beim Verbinden auf.
  Jede Antwort der Anmeldung steht als `login: n bytes` im Log (`logcat -s Hoto:V`), um die 2,3 s aufzuteilen.
