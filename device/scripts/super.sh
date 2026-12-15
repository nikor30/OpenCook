#!/bin/bash
ADB=/root/cookingrobots/.tools/platform-tools/adb
B=/root/cookingrobots/research/private/device-backup/2026-12-15; mkdir -p "$B/partitions"
OUT="$B/partitions/super.img"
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
T="$IP:5555"; $ADB connect $T >/dev/null 2>&1
$ADB -s $T shell 'echo claudelock > /sys/power/wake_lock 2>/dev/null' 2>/dev/null
TOTAL=$(( 2621440 * 1024 ))   # super = 2621440 KiB
CHUNK_MB=256; CHUNKS=10        # 10 x 256MiB = 2560MiB
echo "super total=$TOTAL bytes, $CHUNKS chunks of ${CHUNK_MB}MiB"
: > "$OUT.tmp" 2>/dev/null; [ -f "$OUT.part" ] && cp "$OUT.part" "$OUT.tmp"
have=$(stat -c%s "$OUT.tmp" 2>/dev/null || echo 0)
start=$(( have / (CHUNK_MB*1024*1024) ))
echo "resuming from chunk $start (have $have bytes)"
for c in $(seq $start $((CHUNKS-1))); do
  for try in 1 2 3 4 5; do
    $ADB -s $T exec-out "dd if=/dev/block/by-name/super bs=1M skip=$((c*CHUNK_MB)) count=$CHUNK_MB 2>/dev/null" </dev/null >> "$OUT.tmp" 2>/dev/null
    now=$(stat -c%s "$OUT.tmp"); want=$(( (c+1)*CHUNK_MB*1024*1024 )); [ $((c+1)) -eq $CHUNKS ] && want=$TOTAL
    if [ "$now" -ge "$want" ]; then echo "chunk $c ok ($now/$TOTAL)"; cp "$OUT.tmp" "$OUT.part"; break; fi
    echo "chunk $c short ($now/$want) try$try -> truncate+reconnect"; truncate -s $((c*CHUNK_MB*1024*1024)) "$OUT.tmp"; $ADB connect $T >/dev/null 2>&1; sleep 2
  done
done
final=$(stat -c%s "$OUT.tmp")
if [ "$final" = "$TOTAL" ]; then mv "$OUT.tmp" "$OUT"; rm -f "$OUT.part"; echo "SUPER OK $final bytes"; ( cd "$B/partitions" && sha256sum super.img >> sha256sums.txt ); gzip -1 "$OUT" && echo "gzipped: $(ls -lh $OUT.gz|awk '{print $5}')"; else echo "SUPER INCOMPLETE $final/$TOTAL (kept $OUT.tmp)"; fi
du -sh "$B"
echo SUPER_DONE
