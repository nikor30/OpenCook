# Bimbi: Bluetooth-Ausgabe und Werks-Ziffernmaske

Stand 2026-12-16, am Gerät geprüft (auch über einen Neustart).

## Bimbi als Bluetooth-Quelle (Ausgabe auf einen Lautsprecher)

Der Funkchip (AICSemi AIC8800) und der Android-Stack können A2DP-Quelle. Der Hersteller hat die Rolle nur
abgeschaltet: `profile_supported_a2dp=false` in `/system/app/Bluetooth/Bluetooth.apk` plus Vendor-Prop
`persist.bluetooth.a2dp.sink=true`. Ein statisches Resource-Overlay schaltet sie wieder an; die Sink-Rolle
(Bimbi als Lautsprecher für Handys) geht dabei verloren.

Bauen: `android/btsource-overlay/build.sh` (Quelle im selben Ordner, das APK wird nicht eingecheckt).

Einspielen (adb root, Gerät im Standby):

```bash
adb shell mount -o remount,rw /product
# /product ist voll; ext4 hält seine letzten Blöcke als Reserve zurück → kurz freigeben
adb shell 'echo 0 > /sys/fs/ext4/dm-2/reserved_clusters'
adb push android/btsource-overlay/build/BtSourceOverlay.apk /product/overlay/
adb shell 'chmod 644 /product/overlay/BtSourceOverlay.apk
  chcon u:object_r:vendor_overlay_file:s0 /product/overlay/BtSourceOverlay.apk
  echo 894 > /sys/fs/ext4/dm-2/reserved_clusters; sync; mount -o remount,ro /product
  setprop persist.bluetooth.a2dp.sink false; reboot'
```

Prüfen: `dumpsys bluetooth_manager | grep "A2DP Source State"` → `Enabled`. Lautsprecher einmal in
Einstellungen → Bluetooth antippen; danach verbindet er sich nach Neustarts selbst wieder.

**Lautstärke:** Bimbis AVRCP-Dienst ist aus (`persist.bluetooth.enablenewavrcp=false`), und das Sony-Radio
kann ohnehin kein Absolute Volume. Android dämpft deshalb digital – Index 7 = −42 dB, praktisch stumm.
Einmal `media volume --stream 3 --set 15` (wird pro Ausgabegerät gespeichert), Lautstärke am Lautsprecher
regeln, Regler in OpenCook auf 100 % lassen. AVRCP einschalten hilft nicht: der Dienst setzt die
Bluetooth-Lautstärke beim Verbinden wieder auf 7.

**Ausgabe wählen:** Das Radio der App spielt nach Einstellung (Radio-Bildschirm oder Einstellungen → Radio,
Prefs `output`) über den Lautsprecher (`bluetooth`, Standard) oder im Gerät (`local`). „Bluetooth“ weckt den
Lautsprecher vor dem Start (`BluetoothA2dp.connect`) und wartet bis zu 15 s auf ihn, sonst spielt das Gerät
selbst. „Im Gerät“ nimmt ihm nur den Ton weg (`BluetoothA2dp.setActiveDevice(null)`): die Verbindung und damit
die Steuerung der Anlage bleiben, Android regelt dann wieder den eigenen Lautsprecher. Beides ist versteckte
API (Android 10: mit BLUETOOTH_ADMIN offen).

Rückbau: Overlay löschen (`/product` wie oben beschreibbar machen), `setprop persist.bluetooth.a2dp.sink true`,
Neustart.

**Steuern** lässt sich das Sony-Radio (CMT-X5CDB) seit 2026-12-19 auch: es bietet zwar selbst keinen
Steuerkanal an (sein SDP kennt nur A2DP-Sink, AVRCP und PnP), verbindet sich aber von sich aus zu einem
RFCOMM-Dienst, den OpenCook auf Bimbi bereitstellt – sobald die Bluetooth-Verbindung steht, also nur mit
der Quellenrolle oben. Protokoll: `docs/protocol/sony-tandem.md`.

## Werks-Ziffernmaske abgeschaltet

`com.cvte.systemcontrol` öffnet bei jeder WLAN-Verbindung die Werks-Ziffernmaske („请输入操作码“), wenn die
SSID `/*nam_looc_etvc*/` heißt – Bimbis WLAN heißt so. Die Ecken-Tippgeste öffnet sie ebenfalls. Beide gehen
über einen einzigen Empfänger, der nichts anderes tut:

```bash
adb shell pm disable cvte.mid.factory/cvte.mid.factory.FactoryTestExternOperationReceiver   # Rückbau: pm enable …
```

Damit entfällt auch der Notweg „Code 1123 → ADB-Werkzeug“. Netz-ADB hängt nur an `adb_enabled=1` und
`persist.adb.tcp.port=5555` und kam nach dem Neustart in ~25 s zurück. Letzter Notweg wäre ein
Werksreset (stellt Maske und Code 1123 wieder her; das Overlay in `/product` bleibt, ist aber harmlos).
