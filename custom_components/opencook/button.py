"""Buttons for what is safe from anywhere: stop, pause, resume (asks at the cooker), tare."""

from __future__ import annotations

from typing import Any

from homeassistant.components.button import ButtonEntity
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .const import SOURCE
from .coordinator import OpenCookConfigEntry
from .entity import OpenCookEntity

BUTTONS = ("stop", "pause", "resume", "tare")


async def async_setup_entry(
    hass: HomeAssistant,
    entry: OpenCookConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    async_add_entities(OpenCookButton(entry.runtime_data, key) for key in BUTTONS)


class OpenCookButton(OpenCookEntity, ButtonEntity):
    def __init__(self, coordinator: Any, key: str) -> None:
        super().__init__(coordinator, key)
        self._path = f"/{key}"

    @property
    def available(self) -> bool:
        control = self.coordinator.data.get("control") or {}
        return super().available and bool(control.get("available"))

    async def async_press(self) -> None:
        await self.coordinator.call(self._path, {"source": SOURCE})
