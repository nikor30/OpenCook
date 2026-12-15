# CLAUDE.md – OpenCook

Projekt-Memory für Claude-Sessions. Kurz halten, bei jeder Erkenntnis aktualisieren.

## Projekt
Lokale Steuerung des Xiaomi Smart Cooking Robot EU (`chunmi.mfcp.c3os`) per Docker:
FastAPI-Core + React-Web-GUI + Home Assistant (MQTT Discovery) + Rezept-Konverter.
Fahrplan & Phasen: **KICKSTART.md**. Protokollwissen: **docs/protocol/xiaomi-c3os.md**.

## Status
- Aktuelle Phase: 5/8 – Koch-Modus (Runner) läuft; Read-only-Webansicht, HA-Integration, Statistik. Phase 0 erledigt 2026-10-05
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
