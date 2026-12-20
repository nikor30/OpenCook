"""Settings that can be changed in the web UI: the cooker and the Home Assistant link.

Saved settings (in OC_CONFIG_PATH) take precedence over the OC_* environment defaults. Tokens
never leave the server again: the API only reports whether one is set.
"""

from __future__ import annotations

import json
import os
import re
from pathlib import Path

from pydantic import BaseModel, field_validator

TOKEN_PATTERN = re.compile(r"^[0-9a-f]{32}$")
HOST_PATTERN = re.compile(r"^[A-Za-z0-9.:-]{1,253}$")
SERIAL_PATTERN = re.compile(r"^(http://)?[A-Za-z0-9.-]{1,253}:\d{1,5}$")
HA_URL_PATTERN = re.compile(r"^https?://[A-Za-z0-9.-]{1,253}(:\d{1,5})?$")
HA_TOKEN_PATTERN = re.compile(r"^[A-Za-z0-9._-]{20,600}$")
ENTITY_PATTERN = re.compile(r"^[a-z0-9_]+\.[a-z0-9_]+$")
MAX_HA_ENTITIES = 18


# Read from the environment on every start, never written to the settings file.
ENV_ONLY = {
    "mealie_url",
    "mealie_token",
    "mealie_tokens",
    "ha_notify",
    "ha_dishwasher",
    "ha_fridge",
}


class DeviceSettings(BaseModel):
    ip: str = ""
    token: str = ""
    show_debug: bool = False
    # host:port of the bridge to the cooker's serial port; enables local control.
    serial: str = ""
    ha_url: str = ""
    ha_token: str = ""
    ha_entities: list[str] = []
    # Sensors that say someone is in the kitchen; while none is on, the cooker's screen rests.
    ha_wake: list[str] = []
    # Binary sensors that warn on the screen once they have been on for a while.
    ha_alerts: list[str] = []
    # The to-do list that recipes add their ingredients to.
    ha_shopping: str = ""
    # Mealie keeps the recipes; the core copies them every few minutes (env only, like a secret).
    mealie_url: str = ""
    mealie_token: str = ""
    # Only a Mealie user may change their own favourites: username → their token (env only).
    mealie_tokens: dict[str, str] = {}
    # Whose phone gets the cooker's messages: username → HA notify service (env only).
    ha_notify: dict[str, str] = {}
    # An illuminance sensor: the cooker's screen gets brighter with the light in the room.
    ha_lux: str = ""
    # The dishwasher's entity prefix in Home Assistant, e.g. "siemens_dishwasher" (env only).
    ha_dishwasher: str = ""
    # The same for the fridge, e.g. "kuhlschrank" (env only).
    ha_fridge: str = ""

    @property
    def configured(self) -> bool:
        return bool(self.serial or (self.ip and self.token))

    @property
    def serial_address(self) -> tuple[str, int] | None:
        host, _, port = self.serial.rpartition(":")
        return (host, int(port)) if host and not self.app_url else None

    @property
    def app_url(self) -> str | None:
        """Set when the OpenCook app on the cooker owns the serial port (http://host:port)."""
        return self.serial if self.serial.startswith("http://") else None


class SettingsUpdate(BaseModel):
    ip: str | None = None
    # Empty or missing keeps the stored token.
    token: str | None = None
    show_debug: bool | None = None
    # Empty string removes the serial bridge / the Home Assistant link.
    serial: str | None = None
    ha_url: str | None = None
    ha_token: str | None = None
    ha_entities: list[str] | None = None
    ha_wake: list[str] | None = None
    ha_alerts: list[str] | None = None
    # Empty string removes the shopping list.
    ha_shopping: str | None = None
    # Empty string removes the light sensor.
    ha_lux: str | None = None

    @field_validator("serial")
    @classmethod
    def _check_serial(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip()
        if value and not SERIAL_PATTERN.fullmatch(value):
            raise ValueError("host:port der Brücke oder http://host:port der App auf dem Gerät")
        return value

    @field_validator("ha_url")
    @classmethod
    def _check_ha_url(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip().rstrip("/")
        if value and not HA_URL_PATTERN.fullmatch(value):
            raise ValueError("die Home-Assistant-Adresse hat die Form http://host:8123")
        return value

    @field_validator("ha_token")
    @classmethod
    def _check_ha_token(cls, value: str | None) -> str | None:
        if not value or not value.strip():
            return None
        value = value.strip()
        if not HA_TOKEN_PATTERN.fullmatch(value):
            raise ValueError("das ist kein Home-Assistant-Zugriffstoken")
        return value

    @field_validator("ha_entities", "ha_wake", "ha_alerts")
    @classmethod
    def _check_ha_entities(cls, value: list[str] | None) -> list[str] | None:
        if value is None:
            return None
        value = list(dict.fromkeys(v.strip().lower() for v in value if v.strip()))
        if len(value) > MAX_HA_ENTITIES:
            raise ValueError(f"höchstens {MAX_HA_ENTITIES} Entitäten")
        if bad := [v for v in value if not ENTITY_PATTERN.fullmatch(v)]:
            raise ValueError(f"keine gültige Entität: {bad[0]}")
        return value

    @field_validator("ha_alerts")
    @classmethod
    def _check_ha_alerts(cls, value: list[str] | None) -> list[str] | None:
        if value and (bad := [v for v in value if not v.startswith("binary_sensor.")]):
            raise ValueError(f"Warnungen kommen nur von binary_sensor.*: {bad[0]}")
        return value

    @field_validator("ha_shopping")
    @classmethod
    def _check_ha_shopping(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip().lower()
        if value and not (ENTITY_PATTERN.fullmatch(value) and value.startswith("todo.")):
            raise ValueError("die Einkaufsliste ist eine todo.*-Entität")
        return value

    @field_validator("ha_lux")
    @classmethod
    def _check_ha_lux(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip().lower()
        if value and not (ENTITY_PATTERN.fullmatch(value) and value.startswith("sensor.")):
            raise ValueError("der Lichtsensor ist eine sensor.*-Entität")
        return value

    @field_validator("ip")
    @classmethod
    def _check_ip(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip()
        if not HOST_PATTERN.fullmatch(value):
            raise ValueError("keine gültige IP-Adresse oder kein gültiger Hostname")
        return value

    @field_validator("token")
    @classmethod
    def _check_token(cls, value: str | None) -> str | None:
        if not value or not value.strip():
            return None
        value = value.strip().lower()
        if not TOKEN_PATTERN.fullmatch(value):
            raise ValueError("der Token muss aus 32 Hex-Zeichen bestehen")
        return value


class SettingsView(BaseModel):
    """What the API returns: everything except the token itself."""

    ip: str
    token_set: bool
    token_hint: str | None
    show_debug: bool
    configured: bool
    serial: str
    ha_url: str
    ha_token_set: bool
    ha_entities: list[str]
    ha_wake: list[str]
    ha_alerts: list[str]
    ha_shopping: str
    ha_lux: str

    @classmethod
    def of(cls, settings: DeviceSettings) -> SettingsView:
        return cls(
            ip=settings.ip,
            token_set=bool(settings.token),
            token_hint=f"…{settings.token[-4:]}" if settings.token else None,
            show_debug=settings.show_debug,
            configured=settings.configured,
            serial=settings.serial,
            ha_url=settings.ha_url,
            ha_token_set=bool(settings.ha_token),
            ha_entities=settings.ha_entities,
            ha_wake=settings.ha_wake,
            ha_alerts=settings.ha_alerts,
            ha_shopping=settings.ha_shopping,
            ha_lux=settings.ha_lux,
        )


class SettingsStore:
    def __init__(self, path: Path | None, defaults: DeviceSettings) -> None:
        self._path = path
        self._defaults = defaults

    @classmethod
    def from_env(cls) -> SettingsStore:
        path = os.environ.get("OC_CONFIG_PATH")
        return cls(
            Path(path) if path else None,
            DeviceSettings(
                ip=os.environ.get("OC_DEVICE_IP", ""),
                token=os.environ.get("OC_DEVICE_TOKEN", "").lower(),
                serial=os.environ.get("OC_SERIAL", ""),
                ha_url=os.environ.get("OC_HA_URL", "").rstrip("/"),
                ha_token=os.environ.get("OC_HA_TOKEN", ""),
                ha_entities=[e for e in os.environ.get("OC_HA_ENTITIES", "").split(",") if e],
                ha_wake=[e for e in os.environ.get("OC_HA_WAKE", "").split(",") if e],
                ha_alerts=[e for e in os.environ.get("OC_HA_ALERTS", "").split(",") if e],
                ha_shopping=os.environ.get("OC_HA_SHOPPING", ""),
                mealie_url=os.environ.get("OC_MEALIE_URL", "").rstrip("/"),
                mealie_token=os.environ.get("OC_MEALIE_TOKEN", ""),
                mealie_tokens=dict(
                    pair.split("=", 1)
                    for pair in os.environ.get("OC_MEALIE_TOKENS", "").split(",")
                    if "=" in pair
                ),
                ha_lux=os.environ.get("OC_HA_LUX", ""),
                ha_dishwasher=os.environ.get("OC_HA_DISHWASHER", ""),
                ha_fridge=os.environ.get("OC_HA_FRIDGE", ""),
                ha_notify=dict(
                    pair.split("=", 1)
                    for pair in os.environ.get("OC_HA_NOTIFY", "").split(",")
                    if "=" in pair
                ),
            ),
        )

    def load(self) -> DeviceSettings:
        if self._path is None or not self._path.exists():
            return self._defaults.model_copy()
        saved = json.loads(self._path.read_text(encoding="utf-8"))
        return self._defaults.model_copy(update=saved)

    def save(self, settings: DeviceSettings) -> None:
        if self._path is None:
            self._defaults = settings.model_copy()
            return
        self._path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self._path.with_suffix(".tmp")
        # Contains the device token: readable by the service user only.
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(settings.model_dump_json(indent=2, exclude=ENV_ONLY))
        tmp.replace(self._path)

    def apply(self, update: SettingsUpdate) -> tuple[DeviceSettings, bool]:
        """Store the update; returns the new settings and whether the connection changed."""
        current = self.load()
        changes = update.model_dump(exclude_none=True)
        new = current.model_copy(update=changes)
        self.save(new)
        changed = (new.ip, new.token, new.serial) != (current.ip, current.token, current.serial)
        return new, changed
