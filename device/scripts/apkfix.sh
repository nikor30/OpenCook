#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
B=/root/cookingrobots/research/private/device-backup/2026-12-15
IP=$(cd /root/cookingrobots && python3 -I - <<'PY'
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
)
[ -z "$IP" ] && { echo "robot not found"; exit 1; }
T="$IP:5555"; $ADB connect $T >/dev/null 2>&1
echo "robot $T; pulling APKs..."
mapfile -t LINES < "$B/system/packages.txt"
ok=0; fail=0
for line in "${LINES[@]}"; do
  line="${line%$'\r'}"; line="${line#package:}"
  pkg="${line##*=}"; path="${line%=*}"
  [ -z "$pkg" ] && continue; dst="$B/apks/$pkg.apk"
  want=$($ADB -s $T shell "stat -c%s '$path'" </dev/null 2>/dev/null | tr -d '\r')
  [ -s "$dst" ] && [ "$(stat -c%s "$dst")" = "$want" ] && { ok=$((ok+1)); continue; }
  for try in 1 2 3; do
    $ADB -s $T exec-out "cat '$path'" </dev/null > "$dst" 2>/dev/null
    [ "$(stat -c%s "$dst" 2>/dev/null)" = "$want" ] && { ok=$((ok+1)); break; }
    [ $try -eq 3 ] && { echo "  FAIL $pkg"; fail=$((fail+1)); rm -f "$dst"; }
    $ADB connect $T >/dev/null 2>&1; sleep 1
  done
done
echo "APKs ok=$ok fail=$fail"
echo "apks dir: $(du -sh $B/apks | cut -f1), $(ls -1 $B/apks|wc -l) files"
( cd "$B/apks" && sha256sum *.apk > sha256sums.txt 2>/dev/null )
echo "total backup: $(du -sh $B|cut -f1)"
echo "APKFIX_DONE"
