"""OpenCook: status and remote control of the Xiaomi Smart Cooking Robot via the OpenCook core.

Starting, or turning heat or blade up, is only a request: the core holds it until someone confirms
it on the cooker's own screen. Stop, pause, tare and turning things down act immediately.
"""

from __future__ import annotations

from typing import Any

import voluptuous as vol
from homeassistant.config_entries import ConfigEntryState
from homeassistant.const import Platform
from homeassistant.core import HomeAssistant, ServiceCall, ServiceResponse, SupportsResponse
from homeassistant.exceptions import ServiceValidationError
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .const import DOMAIN, HIFI_PATH, SOURCE
from .coordinator import OpenCookConfigEntry, OpenCookCoordinator

PLATFORMS = [Platform.BINARY_SENSOR, Platform.BUTTON, Platform.MEDIA_PLAYER, Platform.SENSOR]
CONFIG_SCHEMA = cv.config_entry_only_config_schema(DOMAIN)

# The cooker's own levels: 0.5 to 10 in half steps. The core counts those half steps.
SPEED = vol.All(vol.Coerce(float), vol.Range(min=0, max=10))
RUN_FIELDS = {
    vol.Optional("temperature"): vol.All(vol.Coerce(int), vol.Range(min=0, max=150)),
    vol.Optional("speed"): SPEED,
    vol.Optional("reverse"): cv.boolean,
}
DURATION = vol.All(cv.positive_time_period, lambda period: int(period.total_seconds()))
START_SCHEMA = vol.Schema(
    {
        vol.Required("duration"): DURATION,
        vol.Optional("mode", default="manual"): vol.In(
            ["manual", "keep_warm", "knead", "whisk", "gentle"]
        ),
        vol.Optional("name"): cv.string,
        **RUN_FIELDS,
    }
)
ADJUST_SCHEMA = vol.Schema({vol.Optional("duration"): DURATION, **RUN_FIELDS})
HIFI_SCHEMA = vol.Schema(
    {
        vol.Optional("store"): vol.All(vol.Coerce(int), vol.Range(min=1, max=20)),
        vol.Optional("swap"): vol.All(cv.ensure_list, [vol.Coerce(int)], vol.Length(min=2, max=2)),
        vol.Optional("curve"): vol.All(
            cv.ensure_list,
            [vol.All(vol.Coerce(int), vol.Range(min=-10, max=10))],
            vol.Length(min=5, max=5),
        ),
        vol.Optional("wide"): cv.boolean,
        vol.Optional("sleep"): vol.All(vol.Coerce(int), vol.Range(min=0, max=90)),
        vol.Optional("key"): vol.In(["seek_up", "seek_down"]),
    }
)
MESSAGE_SCHEMA = vol.Schema(
    {
        vol.Required("message"): cv.string,
        vol.Optional("title"): cv.string,
        vol.Optional("duration", default=30): vol.All(vol.Coerce(int), vol.Range(min=3, max=600)),
    }
)


def _run_body(data: dict[str, Any]) -> dict[str, Any]:
    body: dict[str, Any] = {"source": SOURCE}
    for ours, theirs in (("duration", "duration_s"), ("temperature", "temp_c")):
        if ours in data:
            body[theirs] = data[ours]
    if "speed" in data:
        body["speed_level"] = round(data["speed"] * 2)
    for key in ("reverse", "mode", "name"):
        if key in data:
            body[key] = data[key]
    return body


async def async_setup(hass: HomeAssistant, config: ConfigType) -> bool:
    def cooker() -> OpenCookCoordinator:
        # shortcut: services go to the first cooker; add a device target once someone owns two.
        for entry in hass.config_entries.async_entries(DOMAIN):
            if entry.state is ConfigEntryState.LOADED:
                coordinator: OpenCookCoordinator = entry.runtime_data
                return coordinator
        raise ServiceValidationError("OpenCook is not set up.")

    async def start(call: ServiceCall) -> ServiceResponse:
        return await cooker().call("/start", _run_body(call.data))

    async def adjust(call: ServiceCall) -> ServiceResponse:
        return await cooker().call("/run", _run_body(call.data), "PUT")

    async def show_message(call: ServiceCall) -> None:
        body = {"text": call.data["message"], "duration_s": call.data["duration"]}
        if "title" in call.data:
            body["title"] = call.data["title"]
        await cooker().call("/message", body)

    async def hifi(call: ServiceCall) -> None:
        await cooker().call("", dict(call.data), "PUT", HIFI_PATH)

    register = hass.services.async_register
    register(DOMAIN, "start", start, START_SCHEMA, supports_response=SupportsResponse.OPTIONAL)
    register(DOMAIN, "adjust", adjust, ADJUST_SCHEMA, supports_response=SupportsResponse.OPTIONAL)
    register(DOMAIN, "show_message", show_message, MESSAGE_SCHEMA)
    register(DOMAIN, "hifi", hifi, HIFI_SCHEMA)
    return True


async def async_setup_entry(hass: HomeAssistant, entry: OpenCookConfigEntry) -> bool:
    coordinator = OpenCookCoordinator(hass, entry)
    await coordinator.async_config_entry_first_refresh()
    entry.runtime_data = coordinator
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass: HomeAssistant, entry: OpenCookConfigEntry) -> bool:
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
