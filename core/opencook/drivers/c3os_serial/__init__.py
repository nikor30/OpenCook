"""Clean-room Treiber für das serielle c3os-Protokoll (`/dev/ttyS2`).

Rekonstruiert aus der eigenen Backup-APK, dokumentiert in docs/protocol/c3os-serial-ttyS2.md.
Diese Schicht ist reiner Codec (kein I/O) und damit ohne Gerät testbar – Pflicht laut
Hartregel „Kein Test gegen das echte Gerät, bevor er gegen den Simulator grün ist".
"""

from __future__ import annotations

from opencook.drivers.c3os_serial.protocol import (
    START,
    CookProfile,
    CRCError,
    DeviceStatus,
    MethodCode,
    Phase,
    build_manual_profile,
    build_program,
    crc16_ccitt,
    decode_frame,
    encode_frame,
    parse_status,
    status_poll_frame,
)

__all__ = [
    "START",
    "CRCError",
    "CookProfile",
    "DeviceStatus",
    "MethodCode",
    "Phase",
    "build_manual_profile",
    "build_program",
    "crc16_ccitt",
    "decode_frame",
    "encode_frame",
    "parse_status",
    "status_poll_frame",
]
