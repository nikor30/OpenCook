# ADR 0005: Lokale Steuerung, Präsenzregel und Home Assistant im Standby

- Status: akzeptiert
- Datum: 2026-12-15
- Ergänzt: ADR 0004 (die Integration ist nicht mehr nur lesend)

## Kontext

Über die serielle Schnittstelle `/dev/ttyS2` lässt sich das Gerät lokal steuern
(docs/protocol/c3os-serial-ttyS2.md, live belegt). Gewünscht ist eine Oberfläche für den
Bildschirm des Geräts, die sich vollständig aus Home Assistant fernsteuern lässt und im Standby
nützliche Home-Assistant-Daten zeigt. Dem steht die harte Regel entgegen: Präsenzbestätigung vor
Heiz- und Messerschritten.

## Entscheidung

1. **Ein Treiber, eine Leitung.** Ist in den Einstellungen eine serielle Brücke (`host:port`)
   eingetragen, liest und steuert `SerialCooker` das Gerät; sonst bleibt es beim lesenden miIO-Zugriff.
   Die Safety-Clamps liegen weiter im Treiber.
2. **Präsenzregel in der API.** Was Heizung oder Messer startet oder hochstellt, führt der Core nur
   sofort aus, wenn die Anfrage vom Bildschirm des Geräts kommt (Absender = Geräte-IP oder
   `OC_PANEL_HOSTS`). Von überall sonst – Handy, Home Assistant – wird daraus eine **Anfrage**
   (HTTP 202), die 120 s lang am Gerät auf Bestätigung wartet. `POST /api/control/confirm` ist für
   alle anderen 403. Stopp, Pause, Tara und alles, was herunterstellt, wirkt von überall sofort.
3. **Home Assistant in beide Richtungen.**
   - HA → Gerät: die Integration ruft die Steuer-API des Cores auf (Dienste `opencook.start`,
     `opencook.adjust`, `opencook.show_message`; Knöpfe Stopp, Pause, Fortsetzen, Tara).
   - Gerät → HA: der Core holt ausgewählte Entitäten (`/api/home`) für den Standby-Bildschirm. Das
     HA-Token bleibt im Core; ein Antippen löst genau einen festen Dienst je Domain aus, Schlösser
     und Alarmanlagen werden nur angezeigt.
4. **Oberfläche ohne Build.** Die Startseite (`panel.html`) ist statisches JavaScript für die
   Chrome-74-WebView des Geräts, mit eigener Feder-Animation (`motion.js`) und Drehknopf-Bedienung.

## Konsequenzen

- „Vollständig fernsteuerbar“ heißt: alles lässt sich aus der Ferne anstoßen, aber ein Start oder
  Höherstellen braucht einen Menschen am Gerät. Ein Start ganz ohne Bestätigung wäre eine Änderung
  der harten Regel und ist bewusst nicht gebaut.
- Die Absender-IP ist die einzige Unterscheidung zwischen Gerät und Ferne. Die API hat keine
  Anmeldung; sie gehört ins eigene Netz, nicht ins Internet. Hinter einem Reverse-Proxy sähe jeder
  Client wie der Proxy aus – dann darf der Proxy nicht in `OC_PANEL_HOSTS` stehen.
- Home Assistant meldet Warmhalten als `cooking` (so meldet es das Gerät).
- `tools/demo.py` startet alles mit Simulator und nachgestelltem Home Assistant, ohne Gerät.
