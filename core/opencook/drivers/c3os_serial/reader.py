"""Read-only-Sicht über den seriellen Transport, erfüllt das `CookerReader`-Protokoll.

Pollt nur STATUS_DATA – löst nichts am Gerät aus. Die reichen Felder (Gewicht, Temperatur,
Drehzahl …) landen in `CookerState.raw`, damit die bestehende API/HA sie ohne Schema-Änderung
anzeigen kann.
"""

from __future__ import annotations

import asyncio
from datetime import datetime, timezone

from opencook.drivers.base import CookerState
from opencook.drivers.c3os_serial.transport import SerialTransport, TransportError


class C3osSerialReader:
    def __init__(self, transport: SerialTransport) -> None:
        self._transport = transport

    async def read_state(self) -> CookerState:
        now = datetime.now(timezone.utc)
        try:
            status = await asyncio.to_thread(self._transport.poll_status)
        except (TransportError, OSError, ValueError):
            return CookerState(reachable=False, updated_at=now)
        return CookerState(
            reachable=True,
            updated_at=now,
            status=status.status,
            status_label=status.status_label,
            remaining_s=status.duration_s,
            fault=status.error_code or None,
            raw={
                "weight_g": status.weight_g,
                "temp_c": status.temp_c,
                "raw_temp_c": status.raw_temp_c,
                "motor_rpm": status.motor_rpm,
                "phase": status.phase,
                "ih_gear": status.ih_gear,
                "top_open": status.top_open,
                "pot_present": status.pot_present,
            },
        )
