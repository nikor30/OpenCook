# device/ — Bimbi (Xiaomi Smart Cooking Robot) working files

Consolidated next to the webapp (`core/`). This README and `scripts/` are tracked; the
**payload dirs (`backup/`, `apks/`, `tools/`) are gitignored** — they hold manufacturer APKs,
firmware/partition images and secrets (Wi-Fi PSKs, device token, adb keys in
`backup/.../app-data.tar.gz`). Never move those into a committable path (project hard rule).

## Layout
- `backup/2026-12-15/` — full device backup: `apks/` (48), `partitions/` (15 complete + partial super),
  `data/app-data.tar.gz`, `system/` state, `README.md` (device identity + restore notes).
- `apks/` — RE targets: `com.chunmi.multicooker3.apk` (cooking app), `com.cvte.chunmi.service.apk`
  (native UART→MCU bridge). Decompile these to recover the real control protocol.
- `tools/` — `platform-tools/adb`, `fkb/fully-kiosk.apk`, `ha-app/ha-minimal.apk`.
- `scripts/` — reusable helpers built this session:
  - locate-by-miIO (device id from `OC_DEVICE_ID`) + adb connect, wakelock, chunked pullers, backup, super.img resume.

## Key facts (see backup/.../README.md for full detail)
- Device: `chunmi.mfcp.c3os` / CM0801K_EN, Allwinner R818 `sun50iw10p1`, Android 10, root (Permissive).
- Control path is **app → com.cvte.chunmi.service → UART (/dev/ttyS2|S3) → MCU**, not miIO
  (miIO set/actions return code 0 but do nothing — explains OpenCook experiment E6).
- Re-enable NET ADB after reboot: join the factory-trigger Wi-Fi SSID `/*nam_looc_etvc*/` (PSK + which AP
  broadcasts it: see `research/private/`, never committed) → factory keypad `1123` → NET ADB → rejoin `home`.
  Robot roams IP + randomizes MAC → find by miIO id. Scripts need `OC_DEVICE_ID` (miIO did) in the environment.
- `super.img` is only partial (2.3/2.5 GB) — Wi-Fi can't sustain the pull; needs USB to complete.
