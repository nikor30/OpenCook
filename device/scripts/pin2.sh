#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
MAC='00:25:92:2f:f7:83'
OUT=/root/cookingrobots/research/private/apks; mkdir -p "$OUT"
APP='/data/app/com.chunmi.multicooker3-4MtPtGALqfjheN70vy101A==/base.apk'
SVC='/system/app/chunmi_C3_Service/chunmi_C3_Service.apk'
deadline=$(( $(date +%s) + 1200 ))
echo "watcher v3 started $(date +%T) — waiting for you to wake Bimbi"
while [ $(date +%s) -lt $deadline ]; do
  for i in $(seq 1 254); do ping -c1 -W1 192.168.10.$i >/dev/null 2>&1 & done; wait
  IP=$(ip neigh | grep -i "$MAC" | awk '{print $1}' | head -1)
  [ -z "$IP" ] && { sleep 2; continue; }
  T="$IP:5555"
  $ADB disconnect $T >/dev/null 2>&1; $ADB connect $T >/dev/null 2>&1; sleep 1
  $ADB -s $T get-state 2>/dev/null | grep -q device || { echo "$(date +%T) $IP up, adb not ready"; sleep 2; continue; }
  echo "$(date +%T) ONLINE $T -> PIN AWAKE NOW"
  $ADB -s $T shell 'settings put system screen_off_timeout 2147483647; svc power stayon true; settings put global stay_on_while_plugged_in 7; settings put global wifi_sleep_policy 2' 2>/dev/null
  sleep 1
  echo "screen_off_timeout=$($ADB -s $T shell settings get system screen_off_timeout 2>/dev/null|tr -d '\r') stay_on=$($ADB -s $T shell settings get global stay_on_while_plugged_in 2>/dev/null|tr -d '\r')"
  # pull APKs (safe read) while window is stable
  for pair in "$APP|$OUT/com.chunmi.multicooker3.apk" "$SVC|$OUT/com.cvte.chunmi.service.apk"; do
    src="${pair%%|*}"; dst="${pair##*|}"
    [ -s "$dst" ] && { echo "have $(basename $dst)"; continue; }
    want=$($ADB -s $T shell "stat -c%s '$src'" 2>/dev/null | tr -d '\r')
    for try in 1 2 3 4; do
      $ADB -s $T exec-out "cat '$src'" > "$dst" 2>/dev/null
      got=$(stat -c%s "$dst" 2>/dev/null)
      if [ -n "$want" ] && [ "$got" = "$want" ]; then echo "OK $(basename $dst) $got bytes"; break; fi
      echo "  $(basename $dst) try$try got=$got want=$want, reconnect"; rm -f "$dst"; $ADB connect $T >/dev/null 2>&1; sleep 2
    done
  done
  echo "ROBOT_STABLE_AT=$IP"; echo "done $(date +%T)"; exit 0
done
echo "$(date +%T) timed out — Bimbi never came online"
