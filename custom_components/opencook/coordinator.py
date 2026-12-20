"""Polls the OpenCook core and sends it control requests."""

from __future__ import annotations

import asyncio
import logging
from typing import Any

import aiohttp
from homeassistant.config_entries import ConfigEntry
from homeassistant.const import CONF_HOST, CONF_PORT
from homeassistant.core import HomeAssistant
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator, UpdateFailed

from .const import CONTROL_PATH, DOMAIN, HIFI_PATH, RADIO_PATH, STATE_PATH, UPDATE_INTERVAL

_LOGGER = logging.getLogger(__name__)

type OpenCookConfigEntry = ConfigEntry[OpenCookCoordinator]


async def fetch_state(session: aiohttp.ClientSession, host: str, port: int) -> dict[str, Any]:
    async with asyncio.timeout(5):
        response = await session.get(f"http://{host}:{port}{STATE_PATH}")
        response.raise_for_status()
        data: dict[str, Any] = await response.json()
        return data


class OpenCookCoordinator(DataUpdateCoordinator[dict[str, Any]]):
    config_entry: OpenCookConfigEntry

    def __init__(self, hass: HomeAssistant, entry: OpenCookConfigEntry) -> None:
        super().__init__(
            hass,
            _LOGGER,
            config_entry=entry,
            name=DOMAIN,
            update_interval=UPDATE_INTERVAL,
        )
        self._session = async_get_clientsession(hass)
        self._host: str = entry.data[CONF_HOST]
        self._port: int = entry.data[CONF_PORT]
        self._base = f"http://{self._host}:{self._port}"

    async def _async_update_data(self) -> dict[str, Any]:
        # The cooker itself being unreachable (standby) is a normal state reported by the API;
        # only a failing OpenCook core makes the entities unavailable.
        try:
            data = await fetch_state(self._session, self._host, self._port)
            async with asyncio.timeout(5):
                response = await self._session.get(f"{self._base}{CONTROL_PATH}")
                # A core without the control API (404) is simply read-only.
                data["control"] = await response.json() if response.status == 200 else {}
                response = await self._session.get(f"{self._base}{RADIO_PATH}")
                data["radio"] = await response.json() if response.status == 200 else {}
                response = await self._session.get(f"{self._base}{HIFI_PATH}")
                data["hifi"] = await response.json() if response.status == 200 else {}
        except (TimeoutError, aiohttp.ClientError, ValueError) as err:
            raise UpdateFailed(f"OpenCook core not reachable: {err}") from err
        return data

    async def call(
        self,
        path: str,
        body: dict[str, Any] | None = None,
        method: str = "POST",
        base: str = CONTROL_PATH,
    ) -> dict[str, Any]:
        """Send a control request. `pending` means: it waits for a confirmation on the cooker."""
        try:
            async with asyncio.timeout(20):  # a stop during the lid lock takes up to 12 s
                response = await self._session.request(
                    method, f"{self._base}{base}{path}", json=body or {}
                )
                data = await response.json(content_type=None)
        except (TimeoutError, aiohttp.ClientError, ValueError) as err:
            raise HomeAssistantError(f"OpenCook core not reachable: {err}") from err
        if response.status >= 400:
            detail = data.get("detail") if isinstance(data, dict) else data
            if isinstance(detail, list):  # validation errors
                detail = "; ".join(str(d.get("msg", d)) for d in detail)
            raise HomeAssistantError(str(detail or f"OpenCook error {response.status}"))
        await self.async_request_refresh()
        return {"pending": response.status == 202}
