#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
B=/root/cookingrobots/research/private/device-backup/2026-12-15
mkdir -p "$B/apks" "$B/partitions" "$B/system" "$B/data"
locate(){ cd /root/cookingrobots; python3 -I - <<'PY'
import socket,time
H=bytes.fromhex("21310020"+"ff"*28); s=socket.socket(2,2); s.settimeout(0.3)
for i in range(1,255):
    try: s.sendto(H,(f"192.168.10.{i}",54321))
    except OSError: pass
end=time.time()+4; hit=""
while time.time()<end:
    try: d,a=s.recvfrom(1024)
    except socket.timeout: continue
    if len(d)>=12 and d[:2]==b'\x21\x31' and int.from_bytes(d[8:12],"big")==int(__import__("os").environ["OC_DEVICE_ID"]): hit=a[0]
print(hit)
PY
}
conn(){ IP=$(locate); [ -z "$IP" ] && { echo "[!] robot not found"; return 1; }; T="$IP:5555"; $ADB connect $T >/dev/null 2>&1; $ADB -s $T get-state 2>/dev/null|grep -q device; }
conn || { echo "cannot reach robot"; exit 1; }
echo "=== robot at $T ; re-assert stay-awake ==="
$ADB -s $T shell 'settings put system screen_off_timeout 2147483647; svc power stayon true' 2>/dev/null

echo "=== [1/5] system state ==="
$ADB -s $T shell 'getprop' > "$B/system/getprop.txt" 2>/dev/null
$ADB -s $T shell 'pm list packages -f' > "$B/system/packages.txt" 2>/dev/null
$ADB -s $T shell 'settings list global; echo ---; settings list system; echo ---; settings list secure' > "$B/system/settings.txt" 2>/dev/null
$ADB -s $T shell 'mount; echo ---; ls -l /dev/block/by-name; echo ---; cat /proc/partitions; echo ---; dumpsys package de.ozerov.fully | head -60; dumpsys package io.homeassistant.companion.android.minimal | head -40' > "$B/system/layout.txt" 2>/dev/null
echo "state saved: $(ls -1 $B/system | tr '\n' ' ')"

echo "=== [2/5] all APKs ($(wc -l < "$B/system/packages.txt") packages) ==="
while read -r line; do
  path=$(echo "$line" | sed 's/^package://; s/=.*//'); pkg=$(echo "$line" | sed 's/.*=//' | tr -d '\r')
  [ -z "$pkg" ] && continue; dst="$B/apks/$pkg.apk"; [ -s "$dst" ] && continue
  want=$($ADB -s $T shell "stat -c%s '$path'" 2>/dev/null|tr -d '\r')
  for try in 1 2 3; do
    $ADB -s $T exec-out "cat '$path'" > "$dst" 2>/dev/null
    got=$(stat -c%s "$dst" 2>/dev/null)
    [ "$got" = "$want" ] && { echo "  apk $pkg ($got)"; break; }
    rm -f "$dst"; conn >/dev/null 2>&1; sleep 1
  done
done < "$B/system/packages.txt"
echo "apks pulled: $(ls -1 $B/apks | wc -l)"

echo "=== [3/5] small partitions ==="
for name in boot recovery dtbo vbmeta vbmeta_system vbmeta_vendor bootloader env misc frp private metadata empty media_data pstore; do
  dst="$B/partitions/$name.img"; [ -s "$dst" ] && continue
  for try in 1 2 3; do
    $ADB -s $T exec-out "dd if=/dev/block/by-name/$name 2>/dev/null" > "$dst" 2>/dev/null
    [ -s "$dst" ] && { echo "  part $name ($(stat -c%s "$dst"))"; break; }
    conn >/dev/null 2>&1; sleep 1
  done
done
( cd "$B/partitions" && sha256sum *.img > sha256sums.txt 2>/dev/null )
echo "partitions: $(ls -1 $B/partitions/*.img 2>/dev/null | wc -l)"

echo "=== [4/5] app data + settings (tar.gz) ==="
for try in 1 2 3; do
  $ADB -s $T exec-out "tar -cz -C / data/data data/system data/misc/adb data/misc/wifi 2>/dev/null" > "$B/data/app-data.tar.gz" 2>/dev/null
  sz=$(stat -c%s "$B/data/app-data.tar.gz" 2>/dev/null)
  [ "${sz:-0}" -gt 1000000 ] && { echo "  app-data.tar.gz ($sz)"; break; }
  conn >/dev/null 2>&1; sleep 2
done

echo "=== [5/5] done ==="
du -sh "$B" 2>/dev/null
echo "BACKUP_COMPLETE $(date +%T)"
