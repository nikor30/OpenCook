#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
B=/root/cookingrobots/research/private/device-backup/2026-12-15
OUT="$B/partitions/super.img"
SRC="$B/partitions/super.img.INCOMPLETE-2.4of2.5GB"
[ -f "$SRC" ] && mv "$SRC" "$OUT.tmp"
[ -f "$OUT" ] && { echo "super.img already complete"; exit 0; }
TOTAL=2684354560
conn(){ IP=$(cd /root/cookingrobots && python3 -I - <<'PY'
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
); [ -z "$IP" ] && return 1; T="$IP:5555"; $ADB connect $T >/dev/null 2>&1; $ADB -s $T get-state 2>/dev/null|grep -q device; }
conn || { echo "robot off-net"; exit 1; }
$ADB -s $T shell 'echo claudelock > /sys/power/wake_lock 2>/dev/null' 2>/dev/null
CH=$((16*1024*1024))   # 16 MiB
while :; do
  have=$(stat -c%s "$OUT.tmp" 2>/dev/null || echo 0)
  [ "$have" -ge "$TOTAL" ] && break
  skip_mb=$(( have / (1024*1024) )); cnt=16
  rem=$(( (TOTAL - have) / (1024*1024) )); [ $rem -lt 16 ] && cnt=$rem
  ok=0
  for try in 1 2 3 4 5; do
    conn || { sleep 3; continue; }
    $ADB -s $T shell 'echo claudelock > /sys/power/wake_lock 2>/dev/null' 2>/dev/null
    before=$(stat -c%s "$OUT.tmp" 2>/dev/null || echo 0)
    $ADB -s $T exec-out "dd if=/dev/block/by-name/super bs=1M skip=$skip_mb count=$cnt 2>/dev/null" </dev/null >> "$OUT.tmp" 2>/dev/null
    after=$(stat -c%s "$OUT.tmp" 2>/dev/null || echo 0)
    gained=$(( after - before )); wantg=$(( cnt*1024*1024 ))
    if [ "$gained" -eq "$wantg" ]; then ok=1; break; fi
    # partial/failed: roll back to clean boundary
    truncate -s "$before" "$OUT.tmp"; sleep 2
  done
  if [ $ok -eq 0 ]; then echo "stuck at $have bytes, giving up this pass"; exit 2; fi
  now=$(stat -c%s "$OUT.tmp"); echo "progress: $now / $TOTAL ($(( now*100/TOTAL ))%)"
done
final=$(stat -c%s "$OUT.tmp")
if [ "$final" = "$TOTAL" ]; then
  mv "$OUT.tmp" "$OUT"; echo "SUPER COMPLETE $final bytes"
  ( cd "$B/partitions" && sha256sum super.img >> sha256sums.txt )
  gzip -1 "$OUT" && echo "gzipped -> $(ls -lh $OUT.gz|awk '{print $5}')"
else echo "still incomplete $final/$TOTAL"; fi
du -sh "$B"; echo SUPER_TAIL_DONE
