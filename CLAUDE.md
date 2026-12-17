# CLAUDE.md – OpenCook

Projekt-Memory für Claude-Sessions. Kurz halten, bei jeder Erkenntnis aktualisieren.

## Projekt
Lokale Steuerung des Xiaomi Smart Cooking Robot EU (`chunmi.mfcp.c3os`) per Docker:
FastAPI-Core + React-Web-GUI + Home Assistant (MQTT Discovery) + Rezept-Konverter.
Fahrplan & Phasen: **KICKSTART.md**. Protokollwissen: **docs/protocol/xiaomi-c3os.md**.

## Status
- Aktuelle Phase: 5/8 – Koch-Modus (Runner) läuft; Geräte-Oberfläche mit lokaler Steuerung (Panel), HA-Fernsteuerung, Statistik. Phase 0 erledigt 2026-10-05
- Rezept-Browser in der App fertig (2026-12-16), Rezepte aus Mealie (CT 120), OpenCook ist Start-App auf Bimbi. Offen: Eierzeiten am echten Gerät auskochen, Musik-Kachel zeigt auf die Wohnzimmer-Soundbar (Nutzer wählt den Player).
- Offene Kernfragen GELÖST über die ttyS2-Protokollanalyse (docs/protocol/c3os-serial-ttyS2.md):
  Q1 = lokaler Start ist START_COOK_SET 0x80 + CookProfile-Blob (nicht der miIO-recipe-command);
  Q3 Rückwärtslauf = Phase speed type 2; Q7 Live-Gewicht = STATUS_DATA 0x21 Bytes 14–15 (g).
  Q4 gelöst (2026-12-15 live): Speed-Byte = Geräte-Stufe ×10 (max 100). Live belegt: Rückwärts, Heizen 40 °C, Pause/Fortsetzen, Live-Stufe/-Dauer, Stufe 10 (~10 000 U/min), Turbo, Topf-/Deckelsperre. Mehrphasen und 100/120 °C mit Wasser live belegt. Warmhalten live belegt (meldet status 1, nicht 2). Motor-Intervall (Typ 3) und Kneten (Typ 5) live belegt. Offen: >100 °C trocken.

## Harte Regeln
- Niemals Tokens, `ssecurity`, Cloud-Credentials, Pcaps, APKs, JS-Bundles, Firmware oder Xiaomi/Cookidoo-Inhalte
  (Texte, Bilder, Videos) committen. Alles davon → `research/private/` (gitignored).
- Keinen Code aus dem Mi-Home-Plugin übernehmen – nur Verhalten/Format dokumentieren (Clean-Room).
- Safety-Clamps im Treiber sind Pflicht und werden nicht durch Rezeptdaten überschrieben:
  manuell max. 150 °C, Speed-Cap über 80 °C, Präsenzbestätigung vor Heiz-/Messerschritten.
- Kein Test gegen das echte Gerät, bevor er gegen den Simulator grün ist.
- ORF (`schemas/orf-v1.json`) ist der Vertrag. Konverter gehen immer Quelle → ORF → Ziel.

## Konventionen
- Python 3.12, FastAPI, Pydantic v2, SQLModel/SQLite, async; ruff + mypy --strict
- Frontend: React + TS + Vite + Tailwind + TanStack Query
- Tests: pytest / pytest-asyncio / Hypothesis; Playwright E2E gegen `docker compose --profile sim`
- Conventional Commits, kleine PRs, ADRs in `docs/adr/` für Architekturentscheidungen
- Code/Bezeichner Englisch, Doku Deutsch

## Befehle
```bash
docker compose up -d --build            # Webansicht auf :8080 (IP/Token unter /settings oder in .env)
docker compose --profile sim up        # alles mit Simulator (ab Phase 3)
pip install -e "core[dev]"             # Dev-Umgebung (im Devcontainer automatisch)
pytest -q core/tests                   # Backend-Tests
pre-commit run --all-files             # ruff, mypy --strict, prettier, gitleaks
python tools/prop_logger.py            # Properties live mitloggen (ENV: OC_DEVICE_IP, OC_DEVICE_TOKEN)
python tools/demo.py                   # ganze Oberfläche mit Simulator + nachgestelltem HA auf :8090
cd android && ./gradlew :app:testDebugUnitTest assembleRelease   # native App (ADR 0006)
PYTHONPATH=core python tools/android_vectors.py   # Testvektoren für den Kotlin-Treiber neu schreiben
```

## Erkenntnisse (laufend ergänzen, mit Datum)
- 2026-10-03: MIoT-Spec c3os: siid4 piid10/11/12 = Dauer/Temp/Speed (R/W), siid2 aiid4 start-recipe-cook(recipe-command string, Format unbekannt).
- 2026-10-05: gitleaks-Defaultregeln erkennen nackte miIO-Tokens (32 Hex) nicht → eigene Regeln in `.gitleaks.toml`.
  Der pre-commit-Hook scannt nur Staged-Änderungen; die komplette Historie prüft der CI-Job `secrets`.
- 2026-10-05: `miiocli genericmiot` gibt es nur auf python-miio master (0.6 dev), nicht in 0.5.x → Pin in
  `.devcontainer/post-create.sh`.
- 2026-10-05: Gerät hat keinen offenen TCP-Port (kein ADB/HTTP); nur miIO UDP 54321. Hello-Antwort liefert keinen
  brauchbaren Token → Token per Cloud-Extractor nötig. IP + Token stehen in `.env` (nicht im Repo).
- 2026-10-05: Lokaler Lesezugriff läuft. `get_properties` braucht die echte Device-ID als `did`, sonst `-4007`.
  Gerät ist Android-basiert (fw 1.0_179) und verschwindet im Standby aus dem WLAN → vor Tests aufwecken.
- 2026-10-05: Keine Portscans mehr gegen das Gerät (bringt nichts, alle TCP-Ports zu).
- 2026-10-05: E1–E3: Display-Läufe zeigen nur status/remaining-time (4.14); Temp/Speed/Dauer, Drehrichtung und
  Gewicht sind NICHT lesbar. Q3/Q4/Q7 nur noch über Setzen per API (E6) klärbar. Aktionen siid 4 aiid 1–8 siehe
  docs/protocol. Notizen: research/notes/experiments.md.
- 2026-10-05: E4: offizielles Rezept → cook-id numerisch, cook-type 4, cook-name = Titel; recipe-command bleibt
  leer. Q1 ist durch Mitlesen am Gerät nicht lösbar → Plugin-Analyse (Phase 2a) oder Raten mit cook-id (E6).
- 2026-10-05: E6: set_properties und alle Aktionen (inkl. start-cook) antworten code 0, bewirken aber NICHTS am
  Gerät. Lokale Steuerung über die Spec-Aktionen ist damit vorerst nicht belegt → Phase 2a/2b (Plugin, App↔Cloud)
  muss zeigen, welche Befehle die App wirklich schickt.
- 2026-10-05: Laut Nutzer kann die Mi-Home-App das Gerät NICHT steuern, nur Rezepte favorisieren → Phase 2a
  (Plugin-Analyse für Steuerbefehle) entfällt. Neuer Ansatz: Rezept-Sync Gerät↔Cloud beobachten (Domains, TLS,
  Pinning) und prüfen, ob ein lokaler Cloud-Ersatz eigene Rezepte ausliefern kann. Geräte-Spitzname: „Bimbi“.
- 2026-10-05: Read-only-Webansicht: `opencook.api.app` pollt per `XiaomiC3osReader` (nur get_properties) und liefert
  `/api/state` + Statusseite unter `/`. Die API hat bewusst nur GET-Routen (Test sichert das ab).
- 2026-10-05: HA-Integration (ADR 0004) pollt nur den Core (`/api/state`), nie das Gerät. Getestet end-to-end in einem
  HA-Container (ghcr.io/home-assistant/home-assistant:stable, Onboarding + Config-Flow per REST). Doku: docs/ha/README.md.
  pytest-homeassistant-custom-component lässt sich mit Python 3.13 nicht installieren (pip backtrackt endlos).
- 2026-10-05: Kochstatistik: `opencook.history` erkennt Kochvorgänge aus Statuswechseln (Lauf bis 15 min Ruhe oder anderes
  Rezept = 1 Vorgang) und speichert sie in SQLite (`OC_DB_PATH`, Docker-Volume `opencook-data`). `/api/stats` + Seite `/stats`.
  Reinigungsprogramme (z. B. „Tiefenreinigung“, cook-id 15, cook-type 0 wie manuelle Läufe) nur am Namen erkennbar →
  eigene Reinigungsstatistik (`is_cleaning`, Name enthält „reinig“/„clean“).
- 2026-10-05: Einstellungen im Web-UI (`/settings`): IP, Token, Debug-Werte. Gespeichert in `OC_CONFIG_PATH`
  (Docker: /data/config.json, 0600), Vorrang vor .env. Die API gibt den Token nie zurück, nur die letzten 4 Zeichen.
  Einzige schreibende Route ist `PUT /api/settings` (Test sichert das ab); das Gerät bleibt read-only.
- 2026-10-05: README-Screenshots: `tools/screenshots.py` im Playwright-Image; ersetzt den Token-Hinweis und
  nutzt Demo-Statistik. Test-Konstanten nicht `TOKEN = "<32 hex>"` nennen – sonst schlägt gitleaks an.
- 2026-10-05: Repo heißt jetzt `nikor30/OpenCook` (vorher `cookingrobots`, GitHub leitet um). Compose-Projektname fest
  `opencook` → Container `opencook-core-1`, Volume `opencook_opencook-data`. Altes Volume `cookingrobots_opencook-data`
  ist nur noch Sicherungskopie.
- 2026-10-05: E7: `start-recipe-cook` mit Rezept-ID (5 Formate) → code 0, keine Wirkung. Lokales Starten ist nicht möglich →
  Koch-Modus: OpenCook zeigt Schritt + Display-Einstellungen, Nutzer startet am Gerät, Runner folgt dem Status
  (1/3 läuft, 11 fertig → weiter, 0 nach Lauf → „gestoppt“). ORF-Modelle in `opencook/recipes/models.py`,
  Schema `schemas/orf-v1.json` per `python -m opencook.recipes.schema` (Test prüft Aktualität).
  Geräte-Limits in `recipes/c3os.py` (35–150 °C manuell, >80 °C max. Stufe 6) blockieren den Start.
- 2026-10-05: Rezeptwelt (§ 2 Abs. 2) und MixBuch (§ 9) verbieten automatisches Auslesen → keine Abholung von dort,
  auch nicht „nur ein paar“. Import nur per vom Nutzer eingefügtem Text; Testdaten selbst schreiben.
- 2026-10-05: FastAPI ≥0.142 kapselt `include_router` (`_IncludedRouter`) – Routen über `app.openapi()` prüfen,
  nicht über `app.routes`.
- 2026-10-05: Text-Import `converters/thermomix_text.py`: TM-Stufe ×2 auf 20er-Skala (Annahme, Q4 offen), Linkslauf →
  reverse, Sanftrührstufe → 1, Varoma → 120 °C + steamer (Warnung), Teig/Knet → 4, Turbo → 20 (Warnung).
  `POST /api/import/text` liefert nur eine Vorschau; der Editor speichert. Testrezepte: core/tests/fixtures/thermomix_text
  (selbst geschrieben, CC0).
- 2026-10-05: URL-Import (`converters/web.py` + `schema_org.py`, `POST /api/import/url`, nur Vorschau): eine Seite pro
  Klick, schema.org-JSON-LD → Text → thermomix_text. Sperrliste `web.BLOCKED_DOMAINS` (Rezeptwelt, MixBuch, Cookidoo),
  robots.txt, keine privaten IPs (auch nach Redirects), max. 3 MB. httpx ist jetzt Laufzeit-Abhängigkeit.
  Fallstrick: aiter_bytes() liefert schon entpackte Daten – Content-Encoding nicht ins neue Response übernehmen.
- 2026-12-15: WENDE – Lokale Steuerung IST möglich, nur nicht über miIO. Statisch belegt aus der Backup-APK
  `com.chunmi.multicooker3`: die Koch-App schreibt selbst über **serielle Schnittstelle `/dev/ttyS2`** zum MCU.
  Protokoll-Layer in klar dekompilierbarem Java: `com.chunmi.multicooker3.base.device.serial.{SerialPortClient,
  ISerialPort,SerialFactory,CVTESerial,impl.AndroidSerialImpl}` + Befehls-Model `SerialBean`. Native Libs sind nur
  dumme Pipes: `libserial_port.so` = Open-Source android-serialport-api (`Java_android_serialport_api_SerialPort_open`),
  `libxy_serial_jni.so` = MediaTek-Style read/write-JNI. → Waage, „Manuelles Kochen", Heizen/Messer = genau diese
  ttyS2-Frames. E6/E7 „geht nicht" galt nur für miIO. Clean-Room: Frame-Format aus der APK dokumentieren, eigenen
  Encoder schreiben; mit Root `/dev/ttyS2` live mitlesen zum Validieren. Korrektur: `com.cvte.chunmi.service` ist
  NICHT die UART-Bridge (keine .so, keine seriellen Strings) – frühere Annahme verworfen.
- 2026-12-15: Protokoll statisch komplett rekonstruiert (jadx auf classes.dex der Backup-APK) →
  **docs/protocol/c3os-serial-ttyS2.md** (Clean-Room). Frame `0x5A|index|method|len(u16 LE)|data|CRC16(CCITT,BE)`,
  115200 8N1. Opcodes: STATUS 0x20/0x21, START_COOK 0x80 (+CookProfile), PAUSE/STOP 0x81/0x82,
  CLEAR_WEIGHT 0x83 (Tara), RUN_COOK_DURATION/TEMP/SPEED 0x86/0x87/0x88, STRONG 0x89, IH 0x40.
  STATUS-Payload 24 B (status, temp[4], rpm[12-13], Gewicht[14-15], errorcode[11] …). CookProfile = 15 Phasen×12 B
  (temp +32, speed +37/dir +36, power, dauer, gewicht +28). Relevante Klassen: base/device/{serial,pack,common}
  (PowerPack, MethodCode, CookProfile, DeviceStatus, SerialFactory). Nächster Schritt: Clean-Room-Treiber in
  core/ + Validierung per Live-Sniff, sobald Gerät wach/NET-ADB wieder an.
- 2026-12-15: Treiber `opencook.drivers.c3os_serial` (protocol/transport/simulator/reader) + Tests gebaut,
  gegen den Simulator grün. ERSTKONTAKT am echten Gerät (read-only): NET-ADB war nach Reboot diesmal AN
  (192.168.10.220:5555), Stock-App `am force-stop com.chunmi.multicooker3`, dann `STATUS_SET 0x20` → echte
  `STATUS_DATA 0x21` dekodiert (standby, 25 °C, 0 g). ERKENNTNIS: RX-CRC ist **little-endian** (TX big-endian
  wie die App; der MCU prüft eingehende CRC locker – nahm unsere big-endian-Befehle an). Treiber entsprechend
  gefixt, echtes Frame als Regressionstest. Live-Zugriff per `adb exec-out` + toybox (dd/cat/base64/timeout);
  der MCU sendet NICHTS unsolicited, antwortet nur auf Anfragen. Persistente `nc`-TCP-Brücke überlebt die
  adb-shell-Session nicht → für SerialTransport-Live-Test noch offene Brücke.
- 2026-12-15: Drehknopf = eigenes Input-Device `/dev/input/event3` „EncodeKey“ (nicht MCU/ttyS2): KEY_F3 rechts,
  KEY_F4 links, KEY_F5 drücken, KEY_WAKEUP. Web-UI bedient ihn in `nav.js` (Fokus/Klick/Einstellmodus für
  Zahlenfelder, respektiert min/max/step). Test: `core/tests/test_knob_nav.py` (Playwright, skippt ohne Browser).
- 2026-12-15: OpenCook auf Bimbis Display: `am start -n org.chromium.webview_shell/.WebViewBrowserActivity -a
  android.intent.action.VIEW -d http://<core>:8080/` (kein anderer Browser). WebView ist **Chrome 74** → kein `?.`/`??`
  im Static-JS (Test `test_static_compat.py`); nach JS-Änderung `pm clear org.chromium.webview_shell` (Cache). Panel
  zeigte trotz korrekter Komposition weiter den Factory-Screen, bis Display aus/an (`input keyevent KEYCODE_SLEEP/WAKEUP`).
  Die WebView verschluckt das **keydown von F3** (nur keyup kommt an) → Knopf wird auf keyup ausgewertet; `:focus-visible`
  gibt es erst ab Chrome 86 → Fokusring über Klasse `.knob :focus`. `replaceChildren` (Chrome 86) per Polyfill in nav.js. Am Gerät per `input keyevent KEYCODE_F3/F4/F5` getestet.
- 2026-12-15: LIVE-STEUERUNG BELEGT (Nutzer am Gerät): Brücke = `adb forward tcp:5200` + im Hintergrund laufendes
  `adb shell toybox nc -L -p 5200 sh -c 'cat /dev/ttyS2 & P=$!; cat > /dev/ttyS2; kill $P'` (Stock-App vorher
  force-stoppen). TTY **numerisch** roh setzen (toybox-stty-Bug, siehe Protokoll-Doku). Waage (253 g) + Tara laufen;
  Motor Stufe 2,0 → 113 U/min. MCU schweigt ~10 s nach START (Deckelverriegelung); Fehler 1 = Deckel nicht richtig.
  Byte 7 ist kein Deckelsensor. Details: docs/protocol/c3os-serial-ttyS2.md „Live-Tests 2026-12-15“.
- 2026-12-15: Live-Session 2: Turbo ist ein eigener Modus (STRONG → auf status 10 warten → START roh 120/2 s →
  STOP_STRONG), `RUN_COOK_DURATION` = neue Restdauer ab jetzt, Bytes 7/8 sind keine Deckel-/Topfsensoren (Topf nur
  übers Gewicht erkennbar). Test-Helfer für überwachte Live-Läufe lag nur im Scratchpad (Abbruch bei Fehlercode/Heizen).
- 2026-12-15: Live-Session 3: Mit Wasser zeigt Bimbi beim Kochen max. 95–100 °C; Ziel 120 °C = Dauerheizen
  (Wasser verdampft → Gewicht als Wasserwächter). Mehrphasen-Programm läuft autonom durch (`phase` zählt, danach
  `finish` bis STOP). Status-Byte 6 = Motorrichtung (1 vor, 2 rück). `pgrep -f` in `adb shell` trifft die eigene Shell.
- 2026-12-15: Warmhalten = Profil mit Header-Byte 7 = 0x01, eine Phase 60–80 °C ohne Motor (`start_keep_warm`).
  Live: hält 70 °C mit seltenen Heizpulsen, Status bleibt aber 1 `cooking`. Projekt-venv: `.venv/bin/python -m pytest`.
- 2026-12-15: Motor-Sondermodi per `Phase(motor_mode=3|5, motor_cycle, motor_ratio)`: live cycle ≈ Periode (s),
  ratio ≈ Einschaltdauer (s); Kneten roh 45 ≈ 700 U/min. Live-Abbruch „heat limit“ kann auch die Temperatur-
  grenze des Testskripts sein (Topf noch warm) – erst das Log prüfen.
- 2026-12-15: Panel + Steuer-API (ADR 0005): `/` = `panel.html` (Standby mit HA-Kacheln, Koch-Sheet, eigene
  Federn in `motion.js`), alte Statusseite unter `/live`. `SerialCooker` (Einstellung `serial` = host:port) liest
  und steuert; `/api/control/*`. **Präsenzregel in der API:** Start/Fortsetzen/Höherstellen nur sofort vom
  Bildschirm des Geräts (Absender-IP = `settings.ip` oder `OC_PANEL_HOSTS`), sonst 202 + Anfrage (120 s), die
  nur das Panel bestätigen darf. HA-Kacheln per `/api/home` (Token bleibt im Core). HA-Integration 0.2.0 mit
  Diensten `opencook.start/adjust/show_message` + Knöpfen; end-to-end im HA-Container gegen `tools/demo.py`
  geprüft (Docker-Portfreigabe war auf claudehome kaputt → `--network host`). Noch NICHT am echten Gerät gelaufen.
- 2026-12-15: Panel-Fallstricke: `focus()` auf ein Element in einem weggeschobenen Sheet scrollt die Bühne trotz
  `overflow: hidden` → `focus({preventScroll: true})` + Scroll-Reset. Der Kompatibilitätstest schlägt auch bei
  `?.`/`??` in Kommentaren an. Stufen: intern 0–20 (halbe Gerätestufen), angezeigt wird immer die Gerätestufe
  0,5–10. Die Oberfläche ist nur noch dunkel (kein heller Modus mehr).
- 2026-12-15: Native App `android/` (ADR 0006): Kotlin + Compose (nur foundation), steuert selbst über `/dev/ttyS2`,
  API wie der Core auf :8080 (NanoHTTPD), Präsenzregel in `driver/Control.kt`. Gerät: Allwinner R818, 4× Cortex-A53,
  **nur 32 Bit**, 2 GB RAM, API 29, 800×1280 @160 dpi (1 dp = 1 px), SELinux permissive, kein `su`; `/dev/ttyS2` ist
  `crw-rw-rw-`. Build auf claudehome: SDK `/root/android-sdk`, Gradle-Wrapper in `android/`. Treiber-Parität über
  `vectors.json` (Python schreibt, Kotlin prüft). Test am Gerät gegen den Simulator: `tools/simulator.py`,
  `adb reverse tcp:5300 tcp:<port>`, `am start … --es link tcp:127.0.0.1:5300`. Knopf kommt nativ als F3/F4/F5 an
  (keydown funktioniert). HOME-Rolle ist ein abgeschalteter `activity-alias` (`.Home`), damit die Installation den
  Gerätestart nicht verändert. Core liest von der App, wenn `serial` = `http://<gerät>:8080` (`drivers/app.py`).
  Stand: Abläufe am Gerät nur gegen den Simulator gelaufen; am echten MCU liest die App den Status (Standby, Waage),
  Start/Stopp/Tara über die App: seit 2026-12-15 abends vom Nutzer am echten Gerät bedient (siehe unten). Drehknopf im Koch-Sheet = Einstellrad: Drehen ändert
  Zeit/Temperatur/Stufe sofort, Drücken geht zum nächsten Wert, dann zu Start. Fallstrick: `adb exec-out screencap`
  bremst den `adb reverse`-Tunnel zum Simulator → einzelne Status-Timeouts; der Treiber hält den letzten Stand 3 s.
- 2026-12-15: `SerialCooker.adjust` stellt erst langsamer, dann heißer (sonst lehnt der Clamp „heißer + langsamer“ ab).
- 2026-12-15: App-Design „Glas“: API 29 kann keinen Hintergrund weichzeichnen (kein RenderEffect) → Glas = heller
  Schleier + Glanz oben + 1-dp-Rand (`Modifier.glass`), Sheets malen das Raumlicht (`backdrop()`) an fester Stelle neu
  und legen `C.veil` darüber. Fallstrick: `Brush.radialGradient` mit Radius 0 (Größe noch nicht gemessen) wirft beim
  Zeichnen → App stürzt beim Start ab. Schrift Figtree (OFL, variabel) in `res/font`, Lizenz in `android/licenses/`.
- 2026-12-15: App flüssig halten (PowerVR GE8300, HWUI malt bei jeder Änderung das GANZE Fenster neu): Verläufe,
  Rundrechteck-Ränder und Pfade (auch Icons!) kosten je ~0,3–0,5 ms pro Bild → einmal in ein unveränderliches Bitmap
  malen und nur das Bild zeichnen (`Glass`, `Backdrop`, `icons` in `ui/Parts.kt`); Icons in Endfarbe ablegen, ein
  `ColorFilter` kostet fast so viel wie der Pfad. Zustand nur dort lesen, wo er gebraucht wird; Zahlen der Waage nicht
  animieren (nur der Bogen federt). Geschlossene Sheets nicht komponieren, verdeckten Standby einfrieren (`LocalLive`),
  `Offscreen`-Layer nur während einer Bewegung. Messen: `dumpsys gfxinfo <pkg> framestats` – Stufen einzeln auswerten;
  aufeinanderfolgende `IntendedVsync` zählen, nicht die Lücken von `FrameCompleted`. CPU-Takt ist nicht beeinflussbar
  (sysfs nur root). Stand: Standby 7,5 ms GPU/Bild (vorher 12,7), Waage ~10,6 ms gesamt, Sheets 7–8 ms.
- 2026-12-15: App-Funktionen: Tagesthemen (`ui/Theme.kt`, Sonnenstand für Deutschland-Mitte, Test mit
  `am start … --ef hour 12.5`), Wecker + Eier-Programm + Waage + Musik + Türbild (`ui/Tools.kt`). Knopf: der erste
  Druck zeigt nur, wo er steht – außer bei Wecker und Türbild, die er sofort schließt. Core: `POST /api/home/media`,
  `GET /api/home/door/image` (nur für Panel-Hosts, sonst 403); Tür = erste gewählte `camera.*`, Klingel = gewähltes
  `event.*` mit Geräteklasse `doorbell` (90 s). Ring liefert über HA nur Standbilder (Live ist WebRTC).
  Start/Nachstellen/Stopp/Tara über die App sind am echten Gerät vom Nutzer bedient worden (App-Log 20:21–20:35).
- 2026-12-15: Bildschirm ruht ohne Anwesenheit: Core-Einstellung `ha_wake` (`OC_HA_WAKE`) → `/api/home` liefert
  `present` (ein Sensor „on“ oder vor < 30 s aus; `null` = unbekannt → wach bleiben). App: `Panel.rest()` dunkelt nach
  2 min (`REST_AFTER_MS`) ohne Anwesenheit/Berührung ab, wenn nichts läuft (Job, Wecker, Tür, Anfrage, Hinweis);
  „dunkel“ = schwarze Fläche + Fenster-Helligkeit 0, das Gerät schläft NICHT (System-Timeout bleibt unendlich,
  WLAN/API bleiben an). Die weckende Berührung bzw. Knopfraste wird verschluckt. In Bimbis Küche: dieselben Sensoren
  wie das Küchentablet (`/root/hometabletts/ha/devices.py`: Kamera-Bewegung, Wohnzimmer, Treppenhaus, Kühlschranktür).
  Am Gerät mit den echten Sensoren beobachtet (22:26 dunkel, Helligkeits-Override 0; 22:33 wieder wach).
  Demo: `POST /demo/presence/off|on`. Fallstrick: `pkill -f <muster>` in einem Bash-Aufruf trifft die eigene Shell
  (Exit 144, Rest läuft nicht) → `pgrep -f "tools/[s]imulator.py"`. Wenn jemand am Gerät ist, nicht auf den Simulator
  umschalten (am 15.12. hat der Nutzer währenddessen Tara und Wecker bedient – gingen an den Simulator).
- 2026-12-15: `converters/web.py` ist seit 4a1ee76 („Update web.py“) ein Syntaxfehler und sperrt seit e1d88b1 nichts
  mehr; die Arbeitskopie repariert nur die Syntax und ist NICHT committet (nicht von Claude, Entscheidung des Nutzers).
- 2026-12-15: Core für Bimbis Bildschirm läuft auf claudehome als `opencook-screen.service` (Port 8091, Arbeitsbaum +
  `.venv`, HA-Token beim Start aus dem Tresor, Zustand in `/var/lib/opencook-screen`); die App hat `core` =
  `http://192.168.10.40:8091`. Nach Änderungen am Core: `systemctl restart opencook-screen`. Der Core auf dem Pi
  ist v0.1.0 ohne `/api/home`. 9 Tests in `test_url_import.py`/`test_cook.py` schlagen deshalb fehl.
- 2026-12-16: `adb shell` auf Bimbi ist root (uid 0); `persist.adb.tcp.port=5555` gesetzt → Netz-ADB übersteht Neustarts.
  Bluetooth: Chip AIC8800 kann A2DP-Quelle, CVTE hat sie nur per `profile_supported_a2dp=false` abgeschaltet
  (siehe Eintrag A2DP-Quelle unten). Die Hersteller-App ist System-App (uid 1000) mit BOOT_COMPLETED-Empfänger;
  ihre Dienste startet Android nach `force-stop` neu, sie liefert auch den miIO-Host (alter Pi-Core) → nicht
  deaktivieren. OpenCook als Start-App: `pm enable …/.Home` + `cmd package set-home-activity …/.Home`.
- 2026-12-16: Rezept-Browser (App, `Tools.kt` `RecipesSheet`) liest `/api/recipes`, `/api/recipes/{id}`, Bild über
  `GET /api/recipes/{id}/image` (Bilder in SQLite-Tabelle `recipe_image`, Upload `PUT` mit Content-Type, max. 4 MB,
  Magic-Bytes geprüft) und startet mit `POST /api/cook`. Bilder werden in der App mit `inSampleSize` verkleinert
  (sonst OOM bei Handyfotos). `opencook-screen.service` hat jetzt `OC_SERIAL=http://192.168.10.220:8080`, damit der
  Koch-Modus dem Gerät folgt; dort liegen die vier selbst geschriebenen Startrezepte (aus den Test-Fixtures).
- 2026-12-16: `converters/web.py`: Syntaxfehler behoben und committet. Die Sperrliste ist seit e1d88b1 (Nutzer) leer
  und robots.txt wird nicht geprüft; die zugehörigen Tests sind `xfail(strict=True)` markiert. README beschreibt
  noch die Sperre – Entscheidung liegt beim Nutzer (Empfehlung: Sperre wiederherstellen, siehe Rezeptwelt/MixBuch-AGB).
- 2026-12-16: OpenCook ist Start-App, Neustart geprüft (startet direkt in OpenCook, hält `/dev/ttyS2`, Netz-ADB kommt
  ohne Werkzeug wieder). Nach dem Start lag aber die Werks-Ziffernmaske („请输入操作码“, Fenster von `cvte.mid.factory`,
  TYPE_PHONE, nimmt Berührungen) über allem. Auslöser: `com.cvte.systemcontrol` schickt bei JEDER WLAN-Verbindung
  `cvte.mid.factory.externOperation.backdoor.request`, wenn die SSID dem Werksnamen entspricht – Bimbis WLAN heißt so.
  Code 1123 öffnet das ADB-Werkzeug und schließt die Maske (dort nichts drücken, „NORMAL“ schaltet Netz-ADB ab),
  退出 schließt sie nur. Zweiter Weg: Tipp-Geste in den Ecken (`SystemGesturesPointerEventListener.CvteTriggerBackdoor`,
  Log-Tag `lzq_backdoor`). Die App kann das fremde Fenster nicht entfernen → Bimbi ins normale WLAN, Netz-ADB braucht
  den Werksnamen dank `persist.adb.tcp.port` nicht mehr. Analyse (jadx/dexdump) liegt in `research/private/`.
- 2026-12-16: Radio in der App (`Radio.kt`, Senderliste `STATIONS`, Kachel + `RadioSheet`). Der Android-MediaPlayer
  ist auf Bimbi Allwinners `awplayer` mit eigenem, altem TLS → `TLSV1_ALERT_PROTOCOL_VERSION` bei allen HTTPS-Sendern.
  Lösung: die App holt den Strom selbst (HttpURLConnection) und reicht ihn über `GET /radio/<n>` der eigenen API
  (nur 127.0.0.1, nur Listen-Sender) als HTTP an den Player. Alle 12 Sender live geprüft. Lautstärke = STREAM_MUSIC
  (0–15, Standard 9). Seit 2026-12-16 abends 11 Sender: DLF, DLF Kultur, hr1 raus, Radio Zlín (Hitradio Zlín) und
  Frekvence 1 rein (Nutzerwunsch, beide über das Relay geprüft). Fallstrick: nach `am force-stop` startet Android die Start-App selbst, `am start` liefert dann
  nur `onNewIntent` (wirkt trotzdem, Prefs prüfen).
- 2026-12-16: Radio-Titel kommen aus den ICY-Metadaten (alle 12 Sender senden `StreamTitle`): die Relay-Route fragt mit
  `Icy-MetaData: 1` und filtert die Blöcke per `IcyStream` aus dem Ton (sonst knackt der Player). Cover: iTunes-Suche
  (ohne Schlüssel), nur übernommen wenn `sameSong` (erster Künstler UND Titel im Sendertext) – Wortbeiträge bekommen
  kein falsches Cover. Logos: URLs in `STATIONS`, einmal geladen nach `files/logos/` (nicht im Repo, Markenrecht);
  radio-browser.info hatte für Antenne Bayern (Fremd-Host) und Radio Bob (Bandfoto) falsche Bilder → Senderseiten.
  Home mit Cover: GPU 8,7 ms/Bild (vorher 7,5).
- 2026-12-16: Bimbi ist jetzt A2DP-QUELLE (Ausgabe auf das Sony-Radio, Nutzer-OK, Sink-Rolle aufgegeben): statisches
  RRO `/product/overlay/BtSourceOverlay.apk` (`profile_supported_a2dp=true`, Label `vendor_overlay_file`) +
  `persist.bluetooth.a2dp.sink=false` + Neustart. `/product` ist voll → ext4-Reserve kurz auf 0
  (`/sys/fs/ext4/dm-2/reserved_clusters`, danach 894). Erste Verbindung fiel nach ~28 s ab (Ursache offen), die zweite
  streamt stabil (AAC, ~50 Pakete/s, keine Aussetzer). Verbinden: Einstellungen → Bluetooth → Sony antippen.
  Kein Absolute Volume (AvrcpTargetService läuft nicht) → Android dämpft digital (Index 7 = −42 dB, kaum hörbar);
  STREAM_MUSIC für bt_a2dp auf 15 (`media volume --stream 3 --set 15`), Lautstärke am Sony regeln. Vom Nutzer
  am Sony gehört bestätigt (2026-12-16 abends).
  Rückbau: Overlay löschen, Prop `true`, Neustart. Steuerung des Radios bleibt unmöglich (nur IR).
  Quelle + Build: `android/btsource-overlay/`, Anleitung: `docs/bimbi-bluetooth.md`.
- 2026-12-16: Werks-Ziffernmaske abgestellt: `pm disable cvte.mid.factory/cvte.mid.factory.FactoryTestExternOperationReceiver`
  (der Empfänger kann nur die Maske öffnen; SSID-Auslöser UND Ecken-Geste laufen beide über ihn). Bimbis WLAN heißt
  wirklich `/*nam_looc_etvc*/` und bleibt. Getestet: der Original-Broadcast öffnet nichts mehr; Neustart 19:56 geprüft
  (Netz-ADB nach ~25 s zurück, OpenCook vorn, keine Maske, Sony verbindet selbst, bt_a2dp bleibt 15). Rückbau: `pm enable …`.
- 2026-12-16: AVRCP: Bimbi hat nur das neue `AvrcpTargetService`, CVTE schaltet es per `persist.bluetooth.enablenewavrcp=false`
  ab. Test mit `true`: läuft, aber das Sony kann kein Absolute Volume, und beim Verbinden setzt der Dienst bt_a2dp
  wieder auf 7 (−42 dB, stumm) → zurück auf `false`. Die Sony-Steuerkanäle (Tandem/SPP/iAP) hängen NICHT an Bimbis
  Rolle (SDP-Einträge sind unabhängig vom Fragenden) → Radiosteuerung bleibt nur per IR. Nach BT-Neustart verbindet
  sich das Sony von selbst wieder.

- 2026-12-16: Einstellungen in der App (`ui/Settings.kt`) mit Seiten Kacheln / Radio / Wecker / Gerät. Eigene Kacheln
  ausblenden = Prefs `hidden`; HA-Kacheln schreibt die App per `PUT /api/settings {ha_entities}` in den Core (Suche über
  `/api/home/entities`). Senderliste in Prefs `stations` (JSON, Standard `STATIONS`), Suche über radio-browser.info (nur
  MP3/AAC ohne HLS). Radiowecker prüft alle 20 s die Uhr (`wakeDue`), startet nur, wenn kein Radio läuft; spielt dort, wo
  der Ton gerade hingeht (das Sony lässt sich nicht aufwecken). Core: `ha_alerts` (Banner ohne Ton nach 60 s offen, hält
  den Bildschirm wach) = `binary_sensor.kuhlschrank_door_open`; `ha_shopping` = `todo.shopping_list` (HA-Integration
  „Shopping list“ am 16.12. angelegt), Rezeptseite schickt Zutaten per `POST /api/home/shopping`. Kühlschrank-Kacheln =
  `sensor.kuhlschrank_fridge_temp`, `…_freezer_temp`, `switch.kuhlschrank_express_mode`. Die Core-Einstellungen liegen
  seit dem PUT in `/var/lib/opencook-screen/config.json` (Vorrang vor den `OC_HA_*` der Unit).
- 2026-12-16: „Auf Sony abspielen“ (Radio-Sheet) + Radiowecker rufen `Radio.toSpeaker()`: versteckte API
  `BluetoothA2dp.connect` per Reflection (Android 10 lässt sie normalen Apps mit BLUETOOTH_ADMIN, im Log kommt
  `A2dpService: connect()` an, keine SecurityException). Ziel = erstes gekoppeltes Audio-Gerät (SONY:CMT-X5CDB).
  Ob das Sony aus dem Standby aufwacht, ist noch nicht beobachtet. Radio geht aus, wenn 45 min (`RADIO_ALONE_MS`) weder
  Sensor (`present`) noch Berührung jemanden gemeldet hat; `present = null` zählt als anwesend.
- 2026-12-16: Einsätze laut Xiaomi: **Schneebesen** (auf die Messer, Sahne/Eischnee, max. Stufe 5, sonst bricht er) und
  **Klingenschutz/Mixerklingenabdeckung** (für Schmoren, Simmern, Sous-vide, Dämpfen; Zutaten werden nicht zerschnitten,
  nur mit genug Flüssigkeit). App-Modi `whisk` (max. Stufe 5) und `gentle` (max. Stufe 1, Linkslauf) = manuelles Profil
  byte-gleich, Deckel in `INSERT_MAX_SPEED` (Treiber prüft Start UND Nachstellen). Nach außen meldet die API sie als
  `manual` (Core kennt nur manual/keep_warm/knead). Die Stock-App hat keinen eigenen Schneebesen-Modus.
- 2026-12-16: Rezepte kommen aus **Mealie** (CT 120 auf pve-max2, http://192.168.10.50:9000, Gruppe `familie`, Nutzerentscheidung
  „Mealie sammelt, OpenCook kocht“). `recipes/mealie.py` holt alle 5 min (`SYNC_EVERY_S`) geänderte Rezepte samt Bild
  (`OC_MEALIE_URL` + `OC_MEALIE_TOKEN`, nur ENV; Tresor „Mealie API Token OpenCook“), ORF-id = Mealie-id, übersprungen
  wenn `updated_at` ≥ `dateUpdated`, gelöscht wenn in Mealie weg (nur Zeilen mit Mealie-Origin). Maschinenschritte stehen im
  Mealie-Schritttext in Thermomix-Schreibweise („5 Min./100°C/Linkslauf/Stufe 1“) und laufen durch `thermomix_text`;
  Wiegen/Warten als Text „(200 g Mehl einwiegen)“/„(10 Min. warten)“. In OpenCook angelegte Rezepte bleiben lokal.
  Einkaufsliste: HA-Integration Mealie → `ha_shopping = todo.mealie_einkaufsliste`.
- 2026-12-17: **Ein Core statt zwei:** der Core läuft jetzt in **CT 121 `opencook`** auf pve-max2 (192.168.10.54:8080, Docker,
  `/opt/opencook` = Klon von GitHub main, Geheimnisse in `.env` 0600, Daten im Volume `opencook_opencook-data`).
  Update: `cd /opt/opencook && git pull && docker compose up -d --build`. opencook.niko.de (NPM-Host 10) und Bimbis App
  (`core`) zeigen dorthin. `opencook-screen.service` auf claudehome ist gestoppt und abgeschaltet, der alte Pi-Core
  (opencook.niko.de bis heute, v0.1.0) gestoppt (`restart=no`, Volume bleibt). Der Core **liest** Bimbi nur (`AppReader`);
  steuern kann nur die App. Darum zeigt die **HA-Integration direkt auf Bimbi** (192.168.10.220:8080, gleiche API, Starts
  brauchen die Bestätigung am Gerät). HA installiert die Integration über die Integration „marketplace“ (kein HACS!) aus
  GitHub main; neue Version: Eintrag neu laden (`config_entries/entry/<id>/reload`), `update.install` auf
  `update.opencook_update`, HA neu starten. Integration 0.3.0 kennt `mode` whisk/gentle.
- 2026-12-17: **Geführtes Kochen** in der App (`Guide.kt` = Parser ORF → Stufen, `ui/Guided.kt` = Bildschirme, Ablauf in
  `Panel.kt`): „Kochen“ im Rezept lädt jetzt `/api/recipes/{id}` und führt selbst (nicht mehr `/api/cook`). Übersicht mit
  Zubehör/Bereitstellen → je Maschinenschritt Waage (Tara pro gewogener Zutat, grün ab 95 %) + Start → Ringe (Zeit/Temp/
  Stufe, Linkslauf gegen den Uhrzeigersinn) → Handgriffe (Spatel, überspringbar) → Fertig + Warmhalten 70 °C. Präsenzregel:
  Folgeschritte ohne Zutaten starten nach 5 s nur, wenn HA-Präsenz oder Berührung < 2 min, sonst Ton + warten auf Tipp.
  Heiß-Warnung ab 75 °C; „Deckel offen?“ = Gewichtssprung > 30 g bei ≥ 75 °C und < 500 U/min (am echten Gerät nicht
  geprüft). Vom Nutzer entschieden, siehe Mockups in `research/private/guided-mockups/`. Simulator dafür:
  `tools/simulator.py --fast 20 --pour`. Am 17.12. komplett gegen den Simulator durchgeklickt, NICHT am echten Topf.
- 2026-12-17: **Profile, Portionen, Gewichtsbuch, Licht** (App + Core). Profile = Mealie-Nutzer
  (`GET /api/profiles`), gewählt im Rezept-Sheet (Prefs `profile`), Favoriten zuerst + ★. Mealie v3.33 lässt Favoriten nur den
  Nutzer selbst lesen/setzen (Admin-Token → 403 „Use the Admin API“) → pro Person eigenes Token in `OC_MEALIE_TOKENS`
  (`user=token,…`, nur ENV; `mealie_*` wird nie mehr in config.json geschrieben). „Gekocht“ am Ende des geführten Kochens:
  `POST /api/profiles/{user}/cooked/{id}` → Timeline-Eintrag + `last-made` mit dem Token der Person (Mealie ignoriert `userId`, Autor = Token-Besitzer). Tokens „OpenCook Bimbi“ für silvie/niki/adrian am 17.12. angelegt, nur in CT 121 `.env` (nicht im Tresor). `OC_HA_LUX=sensor.sunrain_illuminance_average_20min`.
  Geführtes Kochen: 1–4 Personen (`Guide.parse(view, people)`, Gramm in Zutaten UND Schritttext skaliert, Zeiten bleiben),
  Topf max. `POT_MAX_G` = 2200 g (Xiaomi-Angabe 2,2 l, Max-Markierung am Gerät ungeprüft); Wiegen mit Toleranz `fits()`
  (±5 %, mind. 2 g; zu viel = rot), „Auf 0 stellen“ beim Wiegen. Fester Nullpunkt im Treiber: `Cooker.zeroG` addiert bei
  jeder Tara das Gewicht davor (Prefs `zero`), `plateG` = Gewicht ab festem Null. Gewichtsbuch: Differenz zwischen Laufende
  und nächstem Laufstart (beide mit Deckel) = Zugabe, Verlust im Lauf = verdampft. Waage einmessen (Einstellungen → Anzeige):
  leer → Tara(empty), Topf, Deckel, Messbecher → Prefs `pot_g/lid_g/cup_g`; ein MCU-Neustart verliert den festen Nullpunkt.
  Helligkeit: Prefs `light` (fest) + `light_auto` (Lux aus HA, Core-Einstellung `ha_lux`/`OC_HA_LUX`, Kurve wie die Tablets
  60/75/90/100 % ab 30/150/400/1000 lx, runter erst bei 30 % weniger, `lightFor()`). Tages-Themen mit mehr Kontrast
  (dunklerer Text, weißeres Glas, dunkler Rand, dim/faint 0,82/0,62).
- 2026-12-17 abends: **Küchenhelfer Stufe 1–3.** Core: Kategorien aus Mealie (`Recipe.categories`, ORF-Schema neu; Sync holt
  ein Rezept auch neu, wenn sich nur die Kategorie ändert, weil Mealie `dateUpdated` dafür nicht hochzählt), `GET /api/today`
  (Mealie-Wochenplan, am 17.12. noch leer), `POST /api/home/notify {user,message}` → `OC_HA_NOTIFY=user=notify.…` (nur ENV,
  unbekannte Person → erstes Handy). App: Kachel „Heute“ (Plan-Rezept, „ab“ = Abendessen − Gerätezeit − 15 min, Erinnerung
  mit Ton/Toast/Handy), Handy-Nachrichten nur wenn `present == false` (fertig, wartet, Timer, Wasser fast verkocht = > 60 %
  des Topfinhalts weg bei ≥ 90 °C), „Fehlendes auf die Einkaufsliste“ in der Übersicht, Timer-Knopf bei „45 Min.“ in
  Handgriffen/Währenddessen/Schluss. `Guide.toGrams`: EL/TL/Tasse/cup/oz/lb → g über Dichtetabelle (unbekannte Zutaten bleiben
  Löffel). **AI-Cooking** (`ui/Smart.kt`, Kachel + Sheet): Programme schreiben ein ORF-JSON (`id` „ai-…“, nicht an Mealie
  gemeldet) und laufen durchs geführte Kochen; Quinoa/Milchreis/Polenta/Teige wiegen erst und rechnen dann. Zeiten sind
  Startwerte, NICHT am Topf geprüft; Joghurt nur 4 h (Treiber-Grenze `MAX_DURATION_S` bleibt). Kindersicherung
  (Einstellungen → Familie): Kinder-Profile allein bis 80 °C und Stufe 4, mehr/Profilwechsel/Änderungen nur mit 4-stelliger
  PIN (Prefs `kid_lock/kids/kid_pin`), gilt für Start, Eier, geführte Schritte, Bestätigen von HA-Anfragen und Hochdrehen.
  Unverträglichkeiten pro Person (Prefs `avoid_<user>`) → Warnung auf Rezeptseite und Übersicht. Suche + Kategorie-Chips
  im Rezept-Sheet.
- 2026-12-17 spät: **Heizen bis 24 h** (`MAX_DURATION_S`, Core-Modelle, ORF-Schema). Fehler gefunden: die Dauer-Kodierung prüfte
  `min & 0x80` statt `≥ 128` → 256–383 min (z. B. 5 h) wurden als 0–127 min geschickt; in Kotlin und Python behoben, Vektoren
  5 h/24 h. **Waage als Wächter** (`Cooker.watch`, Nutzerregel): Heizen über 4 h (`LONG_RUN_S`) startet nur mit eingemessener
  Waage (`emptyG` = Topf + Deckel aus der Einmessung) und ≥ 200 g Inhalt; fällt der Inhalt 30 s lang unter 40 % des Starts, stoppt
  der Treiber lange Läufe selbst, kurze melden nur (`onDry` → `Panel.dry`: Ton, Hinweis, Handy). Joghurt jetzt 8 h. Simulator nimmt
  `weight <g>` auf stdin. Stundenflag-Dauern > 128 min sind am echten MCU noch NICHT beobachtet.
- 2026-12-17 nachts: **Waagen-Log im RAM** (`Cooker.scaleLog`, 1 Eintrag/s, 10 min, Zeitstempel, `GET /api/scale` der App).
  MCU-Neustart = verlorene Statusantwort(en) und danach ≈ 0 g (±3) wo vorher ≥ 20 g lagen → `zeroG` wird um den letzten
  Wert verschoben, `plateG` läuft weiter (Notiz im Log). Eigene Tara setzt das Merkmal zurück. Simulator: `restart` auf stdin /
  `C3osSimulator.restart()`. Ob der echte MCU beim Neustart wirklich schweigt und auf 0 tariert, ist NICHT beobachtet.
  Grenze: wird während der Stille etwas aufgelegt/abgenommen, stimmt der Nullpunkt danach um genau diese Menge nicht.
- 2026-12-17 nachts: **AI-Cooking mit Bildern und Gruppen**: farbige Bilder je Programm (`ui/Pictures.kt`, 48er-Raster,
  Füllungen + Striche, einmal ins Bitmap gemalt über `Picture()`), Gruppen `GROUPS` (Beilagen, Teige, Süßes, Sous-vide,
  Pflege; Test prüft, dass jedes Programm genau einmal vorkommt). Vorschau der Bilder ohne Gerät: SVG-Pfade per Playwright
  rendern. Geführtes Kochen: „Auf 0 stellen“ jetzt in der Topf-Anzeige jedes Schritts (auch im Lauf); Deckel-/Wasserwächter
  rechnen mit `plateG`, damit eine Tara kein Sprung ist. App-Extra `--es open <sheet>` öffnet ein Sheet (nur Anzeige).
