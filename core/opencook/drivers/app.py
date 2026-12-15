"""State from the OpenCook app on the cooker (android/), which owns the serial port itself.

The app serves the same `/api/state` as this server, so recipes and statistics follow the cooker
without a second connection to the MCU. Control stays with the app: its screen is where presence
is established.
"""

from __future__ import annotations

from datetime import UTC, datetime

import httpx
from pydantic import ValidationError

from opencook.drivers.base import CookerState


class AppReader:
    def __init__(self, url: str, transport: httpx.AsyncBaseTransport | None = None) -> None:
        self._client = httpx.AsyncClient(base_url=url, timeout=3, transport=transport)

    async def read_state(self) -> CookerState:
        try:
            response = await self._client.get("/api/state")
            response.raise_for_status()
            return CookerState.model_validate(response.json())
        except (httpx.HTTPError, ValueError, ValidationError):
            return CookerState(reachable=False, updated_at=datetime.now(UTC))
