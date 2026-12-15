# ADR 0006: Native App auf dem Gerät

- Status: akzeptiert
- Datum: 2026-12-15
- Ergänzt: ADR 0005 (Präsenzregel und Steuer-API bleiben, sie wandern mit auf das Gerät)

## Kontext

Die Oberfläche auf dem Bildschirm des Geräts war bisher eine Webseite des Cores in der WebView
(Chrome 74). Zum Kochen brauchte es damit drei Dinge außerhalb des Geräts: den Core, eine
adb-Verbindung und eine `nc`-Brücke zu `/dev/ttyS2`, die die adb-Sitzung nicht überlebt. Das Gerät
selbst kann mehr: Android 10 (API 29), Allwinner R818 mit vier Cortex-A53 (32 Bit, armeabi-v7a),
2 GB RAM, 800 × 1280 bei 160 dpi, und `/dev/ttyS2` ist für jede App les- und schreibbar.

## Entscheidung

1. **Die App spricht selbst mit dem MCU.** `android/` enthält eine Kotlin-App (Compose, minSdk und
   targetSdk 29), die `/dev/ttyS2` direkt öffnet. Der Treiber ist eine Clean-Room-Portierung von
   `opencook.drivers.c3os_serial` mit denselben Safety-Clamps. Kochen geht damit ohne Core, ohne
   adb und ohne Brücke.
2. **Gleiche Bytes wie der Python-Treiber.** `tools/android_vectors.py` schreibt Testvektoren aus
   dem Python-Treiber; die Kotlin-Tests vergleichen jedes Frame damit, ein Python-Test prüft, dass
   die Datei aktuell ist. Die Abläufe laufen in den Kotlin-Tests gegen den Python-Simulator
   (`tools/simulator.py`).
3. **Die Präsenzregel liegt in der App.** Eine Berührung des Bildschirms oder ein Druck auf den
   Drehknopf ist die Person am Gerät. Die App bietet auf Port 8080 dieselbe API wie der Core
   (`/api/state`, `/api/control/*`); über das Netz wird aus Start, Fortsetzen und Höherstellen immer
   eine Anfrage (202), die nur am Bildschirm bestätigt werden kann. `confirm` ist über das Netz
   immer 403. Im Koch-Sheet ist der Drehknopf das Einstellrad (Drehen ändert den gewählten Wert
   sofort, Drücken geht zum nächsten Wert und dann zu „Start“); sonst bewegt er die Markierung.
4. **Der Core wird optional.** Ist in der App ein OpenCook-Server eingetragen, zeigt der
   Standby-Bildschirm dessen Home-Assistant-Kacheln (`/api/home`) und den aktuellen Rezeptschritt
   (`/api/cook`). Umgekehrt liest der Core den Zustand von der App, wenn unter *Serielle Brücke*
   `http://<gerät>:8080` steht (`opencook.drivers.app.AppReader`); gesteuert wird dann nur an der
   App. Die Home-Assistant-Integration kann direkt auf das Gerät zeigen.
5. **Die Hersteller-App bleibt Startbildschirm.** Beide Apps lesen dieselbe Schnittstelle und dürfen
   nicht gleichzeitig laufen. OpenCook gibt die Schnittstelle frei, sobald eine andere App vorne
   ist und kein eigener Lauf läuft. Als Startbildschirm meldet sich OpenCook erst, wenn jemand das
   ausdrücklich einschaltet (`pm enable io.github.nikor30.opencook/.Home`).

## Folgen

- Drei Kopien der Bedienlogik (Web-Panel, App, HA-Integration) gegen eine API; die Testvektoren
  halten nur die Treiber zusammen, nicht die Oberflächen.
- Die App hat wie der Core keine Anmeldung: jeder im Netz kann stoppen und einen Start anfragen.
- Ein laufender Auftrag wird nicht über einen Neustart der App hinweg gemerkt; das Gerät kocht
  dann weiter, die App zeigt den Lauf aber nicht als ihren an.
- Offen: Turbo, Rezept- und Statistikansicht in der App, Start über das Netz ohne Bildschirm
  (bewusst nicht vorgesehen).
