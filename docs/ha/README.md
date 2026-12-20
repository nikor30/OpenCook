# Home Assistant

Die Integration `custom_components/opencook` zeigt den Live-Zustand des Kochroboters in Home
Assistant an und steuert ihn. Läuft auf dem Gerät die native App (`android/`, der Normalfall),
zeigt die Integration **direkt auf das Gerät** (dessen IP, Port `8080`): die App bietet dieselbe
API wie der Core, und Starts warten immer auf die Bestätigung am Bildschirm. Der OpenCook-Core
liest das Gerät dann nur und kann es nicht steuern – für Rezepte, Statistik und Web-Oberfläche ist
er trotzdem da. Ohne App (Core mit serieller Brücke) zeigt die Integration auf den Core.
Umgekehrt zeigt der Standby-Bildschirm des Geräts ausgewählte Home-Assistant-Entitäten
([unten](#home-assistant-auf-dem-standby-bildschirm)).

## Installation

**HACS:** HACS → ⋮ → Benutzerdefinierte Repositories → `https://github.com/nikor30/OpenCook`,
Typ „Integration“ → OpenCook installieren → HA neu starten.

**Manuell:** den Ordner `custom_components/opencook` nach `<HA-Konfiguration>/custom_components/`
kopieren und HA neu starten.

Danach: Einstellungen → Geräte & Dienste → Integration hinzufügen → **OpenCook** → Host
(IP des Geräts, z. B. `192.168.10.220`) und Port `8080`.

## Entitäten

| Entität | Typ | Inhalt |
| --- | --- | --- |
| Status | Sensor (Enum) | Bereit, Kocht, Pausiert, Schläft, Fehler, Verriegelt den Deckel, Turbo, Fertig, Nicht erreichbar |
| Restzeit | Sensor (Dauer) | Restzeit des laufenden Schritts |
| Fertig um | Sensor (Zeitstempel) | Restzeit + Zeitpunkt der letzten Abfrage; nur während Kochen/Pause |
| Rezept | Sensor | Rezepttitel bzw. `Handbuch` für manuelle Läufe |
| Läuft | Binärsensor | an bei Kochen oder Pause |
| Temperatur, Gewicht, Drehzahl | Sensoren | Topftemperatur, Waage (g), Messer (U/min) – nur mit serieller Brücke |
| Wartet auf Bestätigung | Binärsensor | an, solange ein Start aus der Ferne am Gerät bestätigt werden muss |
| Stopp, Pause, Fortsetzen, Waage auf null | Knöpfe | nur mit serieller Brücke verfügbar |
| Radio | Mediaplayer | nur wenn die Integration direkt auf die App am Gerät zeigt (siehe „Radio“) |
| Anlage | Mediaplayer | die Stereoanlage, die das Gerät über Bluetooth steuert (siehe „Anlage“) |
| Rezept-ID, Modus, Fehlercode, Online | Diagnose | |

„Nicht erreichbar“ heißt: Das Gerät ist im Standby aus dem WLAN gegangen. Die Entitäten werden nur
dann „nicht verfügbar“, wenn der OpenCook-Core selbst nicht antwortet.

## Steuern

Voraussetzung: im Core ist unter Einstellungen → Gerät die serielle Brücke eingetragen.

| Dienst | Felder | Wirkung |
| --- | --- | --- |
| `opencook.start` | `duration` (Pflicht), `temperature` (35–150 °C), `speed` (0,5–10), `reverse`, `mode` (`manual`, `keep_warm`, `knead`, `whisk` = Schneebesen bis Stufe 5, `gentle` = Klingenschutz bis Stufe 1), `name` | Kochauftrag |
| `opencook.adjust` | `duration` (neue Restzeit), `temperature`, `speed`, `reverse` | laufenden Auftrag ändern |
| `opencook.show_message` | `message` (Pflicht), `title`, `duration` (3–600 s) | Nachricht auf dem Bildschirm des Geräts |

**Präsenzregel:** Ein Start, Fortsetzen oder Höherstellen aus Home Assistant ist eine *Anfrage*.
Das Gerät zeigt sie 120 s lang an und führt sie erst aus, wenn jemand am Bildschirm „Starten“
drückt. Solange ist „Wartet auf Bestätigung“ an; die Dienste antworten mit `pending: true`.
Stopp, Pause, Waage auf null und Herunterstellen wirken sofort. Grenzen wie „über 80 °C höchstens
Stufe 3“ prüft der Core und lehnt den Dienstaufruf mit einer Fehlermeldung ab.

```yaml
script:
  nudelwasser:
    alias: Nudelwasser aufsetzen
    sequence:
      - action: opencook.start
        data:
          name: Nudelwasser
          duration: "00:12:00"
          temperature: 100
          speed: 1
      - action: notify.notify
        data:
          message: "Bitte am Kochroboter bestätigen (Deckel zu?)."
```

## Radio

Zeigt die Integration direkt auf die App am Gerät (`http://<gerät>:8080`), gibt es den Mediaplayer
**Radio**: ein/aus, Sender als Quelle, Lautstärke, nächster/voriger Sender, dazu der laufende Titel.
Das Radio gehorcht sofort – anders als Heizung und Messer braucht es keine Bestätigung am Gerät.
„Ein“ ohne Sender spielt den zuletzt gehörten.

```yaml
- action: media_player.select_source
  target: { entity_id: media_player.opencook_radio }
  data: { source: "hr3" }
- action: media_player.volume_set
  target: { entity_id: media_player.opencook_radio }
  data: { volume_level: 0.4 }
```

Der Klangmodus des Mediaplayers ist die **Ausgabe**: „Gerät“ (eigener Lautsprecher) oder der gekoppelte
Bluetooth-Lautsprecher (z. B. „Sony“, wird beim Einschalten des Radios geweckt).

Dahinter steht `GET /api/radio` und `PUT /api/radio` mit `station`, `playing`, `volume` (0–1), `skip` (±1)
oder `output` (`local`/`bluetooth`). Ein aus der Ferne gestartetes Radio geht wie jedes andere nach 45 Minuten ohne
Anwesenheit in der Küche wieder aus.

## Anlage (Sony)

Steuert die App die Stereoanlage über Bluetooth (siehe `docs/protocol/sony-tandem.md`), gibt es den Mediaplayer
**Anlage**: ein/aus („ein“ weckt sie aus der Bereitschaft), Lautstärke in den 31 Stufen der Anlage, Quelle
(Radio = Bimbis Ton, DAB, FM, CD, USB, AUX und die gespeicherten Sender des laufenden Tuners als „DAB · BAYERN 3“),
Klang (ClearAudio+ oder eine Equalizer-Vorgabe), Sender/Titel vor und zurück, laufender Sender und Text.
Schlafend ist die Anlage „aus“; dann erreicht sie nur „ein“.

Alles Weitere geht über den Dienst `opencook.hifi`:

```yaml
- action: opencook.hifi
  data: { sleep: 30 }            # Schlummern in Minuten, 0 = aus
- action: opencook.hifi
  data: { curve: [2, 0, -1, 0, 3] }   # eigene Kurve, 100 Hz … 10 kHz, je −10 … 10
- action: opencook.hifi
  data: { swap: [2, 5] }         # Speicherplätze tauschen (hörbar, ~10 s)
```

Dazu `store` (laufenden Sender auf Platz 1–20 speichern), `wide` (weites Stereo) und `key` (`seek_up`/`seek_down`).
Dahinter steht `GET /api/sony` und `PUT /api/sony`.

## Home Assistant auf dem Standby-Bildschirm

Im Core unter Einstellungen → Home Assistant die Adresse und ein langlebiges Zugangstoken
eintragen (HA: Profil → Sicherheit), dann bis zu 18 Entitäten als Kacheln wählen. Das Token bleibt
im Core und wird nie an den Browser gegeben. Eine `weather`-Entität erscheint oben rechts statt
als Kachel. Antippen schaltet Licht, Schalter, Ventilator und `input_boolean` um, startet Szenen,
Skripte und Knöpfe, fährt Rollläden und pausiert die Wiedergabe. Schlösser, Alarmanlagen, Sensoren,
Kalender und Personen werden nur angezeigt.

## Beispiel-Automation

```yaml
automation:
  - alias: Kochroboter fertig
    triggers:
      - trigger: state
        entity_id: sensor.cooking_robot_status
        to: complete
    actions:
      - action: notify.notify
        data:
          message: "{{ states('sensor.cooking_robot_recipe') }} ist fertig."
```

Nachricht aufs Gerät, wenn die Waschmaschine fertig ist:

```yaml
automation:
  - alias: Waschmaschine fertig am Kochroboter anzeigen
    triggers:
      - trigger: state
        entity_id: binary_sensor.waschmaschine
        to: "off"
    actions:
      - action: opencook.show_message
        data:
          title: Waschmaschine
          message: Die Wäsche ist fertig.
```
