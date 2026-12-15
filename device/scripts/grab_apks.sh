#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
OUT=/root/cookingrobots/research/private/apks; mkdir -p "$OUT"
MAC='00:25:92:2f:f7:83'
APP='/data/app/com.chunmi.multicooker3-4MtPtGALqfjheN70vy101A==/base.apk'
SVC='/system/app/chunmi_C3_Service/chunmi_C3_Service.apk'
deadline=$(( $(date +%s) + 600 ))
echo "watcher started $(date +%T), waiting for robot..."
while [ $(date +%s) -lt $deadline ]; do
  for i in $(seq 1 254); do ping -c1 -W1 192.168.10.$i >/dev/null 2>&1 & done; wait
  IP=$(ip neigh | grep -i "$MAC" | awk '{print $1}' | head -1)
  [ -z "$IP" ] && { echo "$(date +%T) robot off-net, waiting..."; sleep 4; continue; }
  T="$IP:5555"
  $ADB disconnect $T >/dev/null 2>&1; $ADB connect $T >/dev/null 2>&1; sleep 1
  $ADB -s $T get-state 2>/dev/null | grep -q device || { echo "$(date +%T) $IP up but adb not ready"; sleep 3; continue; }
  echo "$(date +%T) ONLINE at $T -> pinning awake"
  $ADB -s $T shell 'settings put system screen_off_timeout 2147483647; svc power stayon true; settings put global wifi_sleep_policy 2' 2>/dev/null
  ok=0
  for pair in "$APP|$OUT/com.chunmi.multicooker3.apk" "$SVC|$OUT/com.cvte.chunmi.service.apk"; do
    src="${pair%%|*}"; dst="${pair##*|}"
    [ -s "$dst" ] && { echo "already have $(basename $dst)"; ok=$((ok+1)); continue; }
    for try in 1 2 3; do
      $ADB -s $T exec-out "cat '$src'" > "$dst" 2>/dev/null
      if [ -s "$dst" ] && $ADB -s $T shell "stat -c%s '$src'" 2>/dev/null | tr -d '\r' | grep -qx "$(stat -c%s "$dst" 2>/dev/null)"; then
        echo "OK $(basename $dst) $(du -h "$dst"|cut -f1)"; ok=$((ok+1)); break
      fi
      echo "  pull try $try incomplete for $(basename $dst), reconnect..."; rm -f "$dst"
      $ADB connect $T >/dev/null 2>&1; sleep 2
    done
  done
  [ $ok -ge 2 ] && { echo "ALL APKS PULLED"; ls -lh "$OUT"; exit 0; }
  sleep 3
done
echo "watcher timed out"; ls -lh "$OUT" 2>/dev/null
