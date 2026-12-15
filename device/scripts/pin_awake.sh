#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
MAC='00:25:92:2f:f7:83'
deadline=$(( $(date +%s) + 600 ))
echo "pin-awake watcher started $(date +%T)"
while [ $(date +%s) -lt $deadline ]; do
  for i in $(seq 1 254); do ping -c1 -W1 192.168.10.$i >/dev/null 2>&1 & done; wait
  IP=$(ip neigh | grep -i "$MAC" | awk '{print $1}' | head -1)
  [ -z "$IP" ] && { echo "$(date +%T) asleep/off-net..."; sleep 4; continue; }
  T="$IP:5555"
  $ADB disconnect $T >/dev/null 2>&1; $ADB connect $T >/dev/null 2>&1; sleep 1
  $ADB -s $T get-state 2>/dev/null | grep -q device || { echo "$(date +%T) $IP up, adb not ready (authorize?)"; sleep 3; continue; }
  echo "$(date +%T) ONLINE $T -> pinning awake"
  $ADB -s $T shell 'settings put system screen_off_timeout 2147483647; svc power stayon true; settings put global wifi_sleep_policy 2; settings put global stay_on_while_plugged_in 7' 2>/dev/null
  sleep 2
  echo "--- verify ---"
  echo "screen_off_timeout: $($ADB -s $T shell settings get system screen_off_timeout 2>/dev/null | tr -d '\r')"
  echo "stay_on_while_plugged_in: $($ADB -s $T shell settings get global stay_on_while_plugged_in 2>/dev/null | tr -d '\r')"
  echo "display state: $($ADB -s $T shell dumpsys power 2>/dev/null | grep -iE 'mWakefulness=|Display Power' | head -2 | tr -d '\r')"
  echo "webview: $($ADB -s $T shell dumpsys webviewupdate 2>/dev/null | grep -i 'Current WebView package' | tr -d '\r')"
  echo "ROBOT_PINNED_AT=$IP"
  exit 0
done
echo "timed out waiting for robot"
