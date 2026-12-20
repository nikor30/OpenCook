"""Home Assistant on the standby screen: a few chosen entities, read over HA's REST API.

The browser never talks to Home Assistant and never sees the access token. Only entities picked
in the settings can be read or pressed, and a press maps to one fixed service per domain. Locks
and alarm panels are display-only on purpose: the panel is an unauthenticated screen in a kitchen.
"""

from __future__ import annotations

import asyncio
import contextlib
import re
import time
from collections.abc import Callable
from datetime import UTC, date, datetime
from typing import Any

import httpx
from pydantic import BaseModel

from opencook.ha.fridge import Fridge, FridgeStore, fridge, fridge_entities
from opencook.ha.washes import WashStats, WashStore
from opencook.settings import DeviceSettings

CACHE_S = 2.0
# domain → the one service a press calls
PRESS: dict[str, tuple[str, str]] = {
    "light": ("homeassistant", "toggle"),
    "switch": ("homeassistant", "toggle"),
    "fan": ("homeassistant", "toggle"),
    "input_boolean": ("homeassistant", "toggle"),
    "humidifier": ("homeassistant", "toggle"),
    "cover": ("cover", "toggle"),
    "scene": ("scene", "turn_on"),
    "script": ("script", "turn_on"),
    "button": ("button", "press"),
    "input_button": ("input_button", "press"),
    "media_player": ("media_player", "media_play_pause"),
}
# what the music sheet may do to a media player
MEDIA: dict[str, str] = {
    "play_pause": "media_play_pause",
    "next": "media_next_track",
    "previous": "media_previous_track",
}
RING_S = 90  # how long a ring at the door counts as "someone is there"
SEEN_S = 30  # a motion sensor that just went off still counts: the screen asks every 2 s
ALERT_AFTER_S = 60  # a door opened for a moment is no news; one left open is
# binary_sensor device_class → what the warning says
ALERT_TEXT = {
    "door": "Tür offen",
    "window": "Fenster offen",
    "garage_door": "Tor offen",
    "opening": "offen",
    "moisture": "Wasser erkannt",
    "smoke": "Rauch erkannt",
    "gas": "Gas erkannt",
    "problem": "Störung",
}
ALERT_SUFFIX = re.compile(r"\s+(door open|door|tür)$", re.IGNORECASE)
SHOWN_DOMAINS = {
    *PRESS,
    "camera",
    "event",
    "sensor",
    "binary_sensor",
    "climate",
    "weather",
    "calendar",
    "timer",
    "person",
    "device_tracker",
    "lock",
    "alarm_control_panel",
    "sun",
    "todo",
    "select",
    "input_select",
}
WEATHER = {
    "sunny": ("sun", "Sonnig"),
    "clear-night": ("moon", "Klar"),
    "partlycloudy": ("partly", "Heiter"),
    "cloudy": ("cloud", "Bewölkt"),
    "fog": ("fog", "Nebel"),
    "rainy": ("rain", "Regen"),
    "pouring": ("rain", "Starkregen"),
    "snowy": ("snow", "Schnee"),
    "snowy-rainy": ("snow", "Schneeregen"),
    "hail": ("snow", "Hagel"),
    "lightning": ("storm", "Gewitter"),
    "lightning-rainy": ("storm", "Gewitter"),
    "windy": ("wind", "Windig"),
    "windy-variant": ("wind", "Windig"),
    "exceptional": ("storm", "Unwetter"),
}
# binary_sensor device_class → (icon, text when on, text when off)
BINARY = {
    "door": ("door", "Offen", "Geschlossen"),
    "garage_door": ("door", "Offen", "Geschlossen"),
    "window": ("door", "Offen", "Geschlossen"),
    "opening": ("door", "Offen", "Geschlossen"),
    "lock": ("lock", "Entriegelt", "Verriegelt"),
    "motion": ("motion", "Bewegung", "Ruhig"),
    "occupancy": ("motion", "Belegt", "Frei"),
    "presence": ("person", "Zu Hause", "Unterwegs"),
    "moisture": ("drop", "Nass", "Trocken"),
    "smoke": ("alert", "Rauch", "OK"),
    "gas": ("alert", "Gas", "OK"),
    "problem": ("alert", "Problem", "OK"),
    "safety": ("alert", "Unsicher", "Sicher"),
    "battery": ("battery", "Schwach", "OK"),
}
SENSOR_ICONS = {
    "temperature": "thermo",
    "humidity": "drop",
    "moisture": "drop",
    "power": "bolt",
    "energy": "bolt",
    "current": "bolt",
    "voltage": "bolt",
    "battery": "battery",
    "carbon_dioxide": "leaf",
    "pm25": "leaf",
    "aqi": "leaf",
    "illuminance": "sun",
}
DOMAIN_ICONS = {
    "light": "bulb",
    "switch": "plug",
    "fan": "fan",
    "input_boolean": "plug",
    "humidifier": "drop",
    "cover": "shade",
    "scene": "scene",
    "script": "scene",
    "button": "scene",
    "input_button": "scene",
    "media_player": "speaker",
    "climate": "thermo",
    "calendar": "calendar",
    "timer": "timer",
    "person": "person",
    "device_tracker": "person",
    "lock": "lock",
    "alarm_control_panel": "lock",
    "sun": "sun",
    "todo": "list",
    "select": "list",
    "input_select": "list",
}
STATES_DE = {
    "on": "An",
    "off": "Aus",
    "open": "Offen",
    "closed": "Geschlossen",
    "opening": "Öffnet",
    "closing": "Schließt",
    "locked": "Verriegelt",
    "unlocked": "Entriegelt",
    "home": "Zu Hause",
    "not_home": "Unterwegs",
    "playing": "Läuft",
    "paused": "Pausiert",
    "idle": "Bereit",
    "standby": "Bereit",
    "active": "Läuft",
    "heating": "Heizt",
    "cooling": "Kühlt",
    "armed_home": "Scharf (zu Hause)",
    "armed_away": "Scharf",
    "disarmed": "Unscharf",
    # Home Connect appliances (operation state, door)
    "run": "Läuft",
    "finished": "Fertig",
    "ready": "Bereit",
    "inactive": "Aus",
    "delayedstart": "Startet später",
    "pause": "Pausiert",
    "actionrequired": "Eingriff nötig",
    "aborting": "Bricht ab",
    "error": "Fehler",
    "above_horizon": "Tag",
    "below_horizon": "Nacht",
}
# Home Connect programs, by what follows "_program_" in the option
# In the order the page offers them: every day first, the care program last.
PROGRAMS_DE = {
    "eco50": "Eco 50°",
    "auto2": "Auto 45–65°",
    "intensiv70": "Intensiv 70°",
    "quick65": "1 Stunde 65°",
    "quick45": "Schnell 45°",
    "glas40": "Glas 40°",
    "nightwash": "Leise",
    "prerinse": "Vorspülen",
    "favorite_001": "Favorit",
    "machinecare": "Maschinenpflege",
}
PHASES_DE = {
    "prerinse": "Vorspülen",
    "mainwash": "Reinigen",
    "finalrinse": "Klarspülen",
    "drying": "Trocknen",
}
# The dishwasher's entities in Home Assistant (integration "Home Connect Local"): part → entity,
# with the device's prefix (setting ha_dishwasher) in place of {}.
DISHWASHER = {
    "state": "sensor.{}_operation_state",
    "remaining": "sensor.{}_remaining_program_time",
    "progress": "sensor.{}_program_progress",
    "phase": "sensor.{}_program_phase",
    "active": "sensor.{}_active_program",
    "selected": "select.{}_selected_program",
    "start": "button.{}_start",
    "abort": "button.{}_abort",
    "power": "switch.{}_power",
    "door": "binary_sensor.{}_door",
    "salt": "sensor.{}_salt",
    "rinse_aid": "sensor.{}_rinse_aid",
    "energy": "sensor.{}_energy_forecast",
    "water": "sensor.{}_water_forecast",
    "care": "sensor.{}_machinecare_remaining_runs",
    "starts": "sensor.{}_start_count",  # with when the last run began and ended
    "delay": "number.{}_start_in",
}
# Extras that can be switched on for the next run: part → name; the entity is switch.{}_<part>.
DISHWASHER_OPTIONS = {
    "half_load": "Halbe Beladung",
    "variospeedplus": "varioSpeed Plus",
    "intensiv_zone": "Intensivzone",
    "hygiene_plus": "Hygiene Plus",
    "silence_on_demand": "Leise auf Abruf",
    "extra_dry": "Extra trocken",
}
SUPPLIES = {"salt": "Salz", "rinse_aid": "Klarspüler"}
SUPPLY_DE = {"full": "Genug", "nearly_empty": "Fast leer", "empty": "Leer"}
# What the machine asks for: part → note; the entity is binary_sensor.{}_<part>.
DISHWASHER_PROBLEMS = {
    "smart_filter_cleaning": "Filter reinigen",
    "water_heater_calcified": "Entkalken",
    "machine_care": "Maschinenpflege fällig",
}
ACTIVE_STATES = {"on", "open", "opening", "unlocked", "home", "playing", "active", "heating"}
WEEKDAYS = ["Mo.", "Di.", "Mi.", "Do.", "Fr.", "Sa.", "So."]


class Choice(BaseModel):
    id: str
    name: str


class Tile(BaseModel):
    entity_id: str
    domain: str
    icon: str
    name: str
    value: str
    detail: str | None = None
    active: bool = False
    pressable: bool = False
    available: bool = True
    # running timers: when it ends (the page counts down itself)
    until: datetime | None = None
    # media players: 0–1
    volume: float | None = None


class Door(BaseModel):
    """The chosen camera, and whether the chosen doorbell rang a moment ago."""

    entity_id: str
    name: str
    ringing: bool = False
    rung: datetime | None = None


class Toggle(BaseModel):
    id: str
    name: str
    on: bool
    available: bool


class Supply(BaseModel):
    name: str
    text: str  # "Genug", "Fast leer", "Leer"
    ok: bool


class Dishwasher(BaseModel):
    state: str  # Home Connect: inactive, ready, run, finished, …
    text: str  # the same in German
    program: str | None = None  # what runs, otherwise what is chosen
    phase: str | None = None
    remaining_min: int | None = None
    progress: float | None = None  # 0–1
    door_open: bool | None = None
    power: bool | None = None
    can_start: bool = False
    can_abort: bool = False
    selected: str | None = None
    programs: list[Choice] = []  # empty while nothing can be chosen
    options: list[Toggle] = []
    notes: list[str] = []  # what the machine asks for, e.g. "Filter reinigen"
    supplies: list[Supply] = []
    # Percent on the machine's own scale, forecast for the program that runs or is chosen.
    energy: int | None = None
    water: int | None = None
    care_in: int | None = None  # runs until the machine asks for its care program
    brand: str | None = None  # as Home Assistant knows the device
    model: str | None = None
    start_in_s: int | None = None  # the next start waits this long; None: cannot be set
    stats: WashStats | None = None


class HomeView(BaseModel):
    configured: bool
    reachable: bool = False
    error: str | None = None
    weather: Tile | None = None
    door: Door | None = None
    tiles: list[Tile] = []
    # Someone is in the kitchen, says a chosen sensor; None when no sensor can tell.
    present: bool | None = None
    # Warnings for the screen, e.g. "Kühlschrank: Tür offen".
    alerts: list[str] = []
    # A shopping list is chosen: recipes can add their ingredients.
    shopping: bool = False
    # Light in the room in lux, when a sensor is chosen and reports a number.
    lux: float | None = None
    dishwasher: Dishwasher | None = None
    fridge: Fridge | None = None


class EntityOption(BaseModel):
    entity_id: str
    name: str


def _number(value: Any, digits: int = 1) -> str | None:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    text = f"{number:.{digits if abs(number) < 100 else 0}f}"
    if "." in text:
        text = text.rstrip("0").rstrip(".")
    return text.replace(".", ",")


def _label(state: str) -> str:
    """A state or option in German, as far as it is known."""
    program = state.rpartition("_program_")[2]
    return STATES_DE.get(state) or PROGRAMS_DE.get(program) or program.replace("_", " ")


def _minutes(value: Any, unit: Any) -> int | None:
    seconds = {"h": 3600, "min": 60, "s": 1}.get(str(unit))
    try:
        return round(float(value) * seconds / 60) if seconds else None
    except (TypeError, ValueError):
        return None


def _duration(value: Any, unit: Any) -> str | None:
    """Hours and minutes of a duration sensor: 4.17 h → 4:10 h."""
    minutes = _minutes(value, unit)
    return None if minutes is None else f"{minutes // 60}:{minutes % 60:02d} h"


def _when(start: str, all_day: bool, today: date) -> str | None:
    try:
        moment = datetime.fromisoformat(start)
    except ValueError:
        return None
    days = (moment.date() - today).days
    day = {0: "Heute", 1: "Morgen"}.get(days) or (
        f"{WEEKDAYS[moment.weekday()]} {moment.day}.{moment.month}."
    )
    return day if all_day else f"{day} {moment:%H:%M}"


def tile(entity: dict[str, Any], today: date) -> Tile:
    """Turn one Home Assistant state object into what the standby screen shows."""
    entity_id: str = entity["entity_id"]
    domain = entity_id.split(".", 1)[0]
    state = str(entity.get("state", "unknown"))
    attrs: dict[str, Any] = entity.get("attributes") or {}
    available = state not in ("unavailable", "unknown")
    out = Tile(
        entity_id=entity_id,
        domain=domain,
        icon=DOMAIN_ICONS.get(domain, "dot"),
        name=str(attrs.get("friendly_name") or entity_id),
        value=STATES_DE.get(state, state) if available else "–",
        active=state in ACTIVE_STATES,
        pressable=available and domain in PRESS,
        available=available,
    )
    if not available:
        return out
    device_class = str(attrs.get("device_class"))

    if domain == "sensor":
        out.icon = SENSOR_ICONS.get(device_class, "gauge")
        number = _number(state)
        unit = attrs.get("unit_of_measurement")
        out.value = f"{number or _label(state)}{f' {unit}' if unit else ''}"
        if device_class == "duration":
            out.value = _duration(state, unit) or out.value
        if device_class == "timestamp":  # e.g. when the dishwasher is done: the screens count down
            with contextlib.suppress(ValueError):
                out.until = datetime.fromisoformat(state)
    elif domain == "binary_sensor":
        icon, on, off = BINARY.get(device_class, ("dot", "An", "Aus"))
        out.icon, out.value = icon, on if state == "on" else off
    elif domain == "light" and state == "on" and attrs.get("brightness") is not None:
        out.detail = f"{round(attrs['brightness'] / 255 * 100)} %"
    elif domain == "cover" and attrs.get("current_position") is not None:
        out.detail = f"{attrs['current_position']} %"
    elif domain in ("scene", "script", "button", "input_button"):
        out.value, out.active = "Ausführen", False
    elif domain == "climate":
        current = _number(attrs.get("current_temperature"))
        target = _number(attrs.get("temperature"))
        action = str(attrs.get("hvac_action"))
        out.value = f"{current}°" if current else STATES_DE.get(state, state)
        out.detail = " · ".join(
            part for part in (f"Ziel {target}°" if target else None, STATES_DE.get(action)) if part
        )
        out.active = action in ("heating", "cooling")
    elif domain == "media_player":
        title, artist = attrs.get("media_title"), attrs.get("media_artist")
        out.detail = " – ".join(str(p) for p in (title, artist) if p) or None
        out.pressable = state in ("playing", "paused")
        with contextlib.suppress(TypeError, ValueError):
            out.volume = min(1.0, max(0.0, float(attrs.get("volume_level"))))  # type: ignore[arg-type]
    elif domain == "weather":
        icon, text = WEATHER.get(state, ("cloud", state))
        temperature = _number(attrs.get("temperature"), 0)
        out.icon, out.detail = icon, text
        out.value = f"{temperature}°" if temperature else text
    elif domain == "calendar":
        out.value = str(attrs.get("message") or "Kein Termin")
        out.detail = _when(str(attrs.get("start_time", "")), bool(attrs.get("all_day")), today)
    elif domain in ("select", "input_select"):
        out.value = _label(state)
    elif domain == "todo":
        out.value = f"{state} offen"
    elif domain == "timer" and state == "active":
        with contextlib.suppress(ValueError):
            out.until = datetime.fromisoformat(str(attrs.get("finishes_at")))
    return out


def dishwasher(parts: dict[str, dict[str, Any]]) -> Dishwasher | None:
    """The dishwasher's page from its Home Assistant states ([parts]: see DISHWASHER)."""

    def state(part: str) -> str | None:
        value = str(parts.get(part, {}).get("state", "unavailable"))
        return None if value in ("unavailable", "unknown") else value

    def whole(part: str) -> int | None:
        with contextlib.suppress(TypeError, ValueError):
            return round(float(state(part)))  # type: ignore[arg-type]
        return None

    now = state("state")
    if now is None:
        return None
    running = now in ("run", "pause", "delayedstart", "aborting")
    chosen = parts.get("selected", {}).get("attributes") or {}
    program = state("active") if running or now == "finished" else state("selected")
    remaining = parts.get("remaining", {})
    unit = (remaining.get("attributes") or {}).get("unit_of_measurement")
    progress = _number(state("progress"))
    order = list(PROGRAMS_DE.values())
    return Dishwasher(
        state=now,
        text=_label(now),
        program=_label(program) if program else None,
        phase=PHASES_DE.get(state("phase") or "") if running else None,
        remaining_min=_minutes(state("remaining"), unit) if running else None,
        progress=float(progress.replace(",", ".")) / 100 if progress and running else None,
        door_open=None if state("door") is None else state("door") == "on",
        power=None if state("power") is None else state("power") == "on",
        can_start=str(parts.get("start", {}).get("state")) != "unavailable" and not running,
        can_abort=str(parts.get("abort", {}).get("state")) != "unavailable" and running,
        selected=state("selected"),
        programs=sorted(
            (Choice(id=str(o), name=_label(str(o))) for o in chosen.get("options") or []),
            key=lambda c: order.index(c.name) if c.name in order else len(order),
        )
        if state("selected")
        else [],
        options=[
            Toggle(id=part, name=name, on=state(part) == "on", available=state(part) is not None)
            for part, name in DISHWASHER_OPTIONS.items()
            if part in parts
        ],
        notes=[note for part, note in DISHWASHER_PROBLEMS.items() if state(part) == "on"],
        supplies=[
            Supply(name=name, text=SUPPLY_DE[level], ok=level == "full")
            for part, name in SUPPLIES.items()
            if (level := state(part) or "") in SUPPLY_DE
        ],
        energy=whole("energy"),
        water=whole("water"),
        care_in=whole("care"),
        start_in_s=whole("delay"),
    )


def dishwasher_entities(prefix: str) -> dict[str, str]:
    """Part → entity id of the dishwasher with this prefix; empty when none is set."""
    if not prefix:
        return {}
    switches = {part: "switch.{}_" + part for part in DISHWASHER_OPTIONS}
    problems = {part: "binary_sensor.{}_" + part for part in DISHWASHER_PROBLEMS}
    parts = DISHWASHER | switches | problems
    return {part: entity.format(prefix) for part, entity in parts.items()}


def _lux(state: str) -> float | None:
    try:
        return float(state)
    except ValueError:  # "unavailable", "unknown"
        return None


def present(sensors: list[dict[str, Any]], now: datetime) -> bool | None:
    """Whether a sensor is on or went off a moment ago; None when none of them answers."""
    known = [s for s in sensors if s.get("state") in ("on", "off")]
    if not known:
        return None

    def recent(sensor: dict[str, Any]) -> bool:
        try:
            changed = datetime.fromisoformat(str(sensor.get("last_changed")))
            return 0 <= (now - changed).total_seconds() < SEEN_S
        except (ValueError, TypeError):  # no time, or one without a zone
            return False

    return any(s["state"] == "on" or recent(s) for s in known)


def alerts(sensors: list[dict[str, Any]], now: datetime) -> list[str]:
    """A line for every chosen sensor that has been on for at least ALERT_AFTER_S."""
    out = []
    for sensor in sensors:
        if sensor.get("state") != "on":
            continue
        try:
            changed = datetime.fromisoformat(str(sensor.get("last_changed")))
            if (now - changed).total_seconds() < ALERT_AFTER_S:
                continue
        except (ValueError, TypeError):  # no time: it is on, so say so
            pass
        attrs = sensor.get("attributes") or {}
        name = ALERT_SUFFIX.sub("", str(attrs.get("friendly_name") or sensor["entity_id"]))
        out.append(f"{name}: {ALERT_TEXT.get(str(attrs.get('device_class')), 'meldet sich')}")
    return out


def door(entities: list[dict[str, Any]], now: datetime) -> Door | None:
    """The first chosen camera is the door; a chosen doorbell event makes it ring for a while."""
    camera = next((e for e in entities if e["entity_id"].startswith("camera.")), None)
    if camera is None:
        return None
    name = (camera.get("attributes") or {}).get("friendly_name") or "Tür"
    # Ring calls its still picture "Haustür Snapshot"; at the stove it is just the door.
    out = Door(entity_id=camera["entity_id"], name=str(name).removesuffix(" Snapshot"))
    for e in entities:
        bell = (e.get("attributes") or {}).get("device_class") == "doorbell"
        if e["entity_id"].startswith("event.") and bell:
            with contextlib.suppress(TypeError, ValueError):  # "unknown" until the first ring
                out.rung = datetime.fromisoformat(str(e.get("state")))
                out.ringing = 0 <= (now - out.rung).total_seconds() < RING_S
    return out


class HomeAssistant:
    def __init__(
        self,
        transport: httpx.AsyncBaseTransport | None = None,
        today: Callable[[], date] = date.today,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
        washes: WashStore | None = None,
        fridges: FridgeStore | None = None,
    ) -> None:
        self._client = httpx.AsyncClient(timeout=4.0, transport=transport)
        self._today = today
        self._now = now
        self._cache: tuple[float, tuple[str, ...], HomeView] | None = None
        self._washes = washes
        self._fridges = fridges
        self._named: tuple[str, str | None, str | None] | None = None  # entity, brand, model
        # What the run in progress is, and the end of the last run kept (see _watch).
        self._running: tuple[str | None, int | None, int | None] | None = None
        self._kept: datetime | None = None

    async def close(self) -> None:
        await self._client.aclose()

    def _headers(self, settings: DeviceSettings) -> dict[str, str]:
        return {"Authorization": f"Bearer {settings.ha_token}"}

    async def view(self, settings: DeviceSettings) -> HomeView:
        if not (settings.ha_url and settings.ha_token):
            return HomeView(configured=False)
        key = (
            settings.ha_url,
            *settings.ha_entities,
            "",
            *settings.ha_wake,
            "",
            *settings.ha_alerts,
            settings.ha_shopping,
            settings.ha_lux,
            settings.ha_dishwasher,
            settings.ha_fridge,
        )
        if self._cache and self._cache[1] == key and time.monotonic() - self._cache[0] < CACHE_S:
            return self._cache[2]
        view = await self._fetch(settings)
        self._cache = (time.monotonic(), key, view)
        return view

    async def _fetch(self, settings: DeviceSettings) -> HomeView:
        async def one(entity_id: str) -> dict[str, Any]:
            response = await self._client.get(
                f"{settings.ha_url}/api/states/{entity_id}", headers=self._headers(settings)
            )
            if response.status_code == 404:
                return {"entity_id": entity_id, "state": "unavailable"}
            response.raise_for_status()
            found: dict[str, Any] = response.json()
            return found

        try:
            entities = list(await asyncio.gather(*(one(e) for e in settings.ha_entities)))
            sensors = list(await asyncio.gather(*(one(e) for e in settings.ha_wake)))
            warnings = list(await asyncio.gather(*(one(e) for e in settings.ha_alerts)))
            light = await one(settings.ha_lux) if settings.ha_lux else None
            machine = dishwasher_entities(settings.ha_dishwasher)
            washing = dict(
                zip(machine, await asyncio.gather(*(one(e) for e in machine.values())), strict=True)
            )
            cold = fridge_entities(settings.ha_fridge)
            cooling = dict(
                zip(cold, await asyncio.gather(*(one(e) for e in cold.values())), strict=True)
            )
            tiles = [
                tile(e, self._today())
                for e in entities
                if e["entity_id"].split(".", 1)[0] not in ("camera", "event")
            ]
            if not entities:  # still report whether address and token work
                check = await self._client.get(
                    f"{settings.ha_url}/api/", headers=self._headers(settings)
                )
                check.raise_for_status()
        except httpx.HTTPStatusError as err:
            denied = err.response.status_code in (401, 403)
            error = "Token abgelehnt" if denied else f"Fehler {err.response.status_code}"
            return HomeView(configured=True, error=error)
        except (httpx.HTTPError, ValueError, KeyError):
            return HomeView(configured=True, error="Home Assistant nicht erreichbar")
        page = dishwasher(washing)
        if page:
            page.brand, page.model = await self._dish_name(settings)
            self._watch(washing, page)
        weather = next((t for t in tiles if t.domain == "weather"), None)
        return HomeView(
            configured=True,
            reachable=True,
            weather=weather,
            door=door(entities, self._now()),
            tiles=[t for t in tiles if t is not weather],
            present=present(sensors, self._now()),
            alerts=alerts(warnings, self._now()),
            shopping=bool(settings.ha_shopping),
            lux=_lux(light["state"]) if light else None,
            dishwasher=page,
            fridge=fridge(cooling, self._fridges, self._today(), self._now()) if cold else None,
        )

    async def _dish_name(self, settings: DeviceSettings) -> tuple[str | None, str | None]:
        """Brand and model of the dishwasher as Home Assistant knows them; asked once."""
        state = DISHWASHER["state"].format(settings.ha_dishwasher)
        if self._named and self._named[0] == state:
            return self._named[1:]
        try:
            template = "|".join(
                f"{{{{ device_attr('{state}', '{attr}') }}}}"
                for attr in ("manufacturer", "model_id")
            )
            named = await self._client.post(
                f"{settings.ha_url}/api/template",
                headers=self._headers(settings),
                json={"template": template},
            )
            named.raise_for_status()
            brand, model = (None if t in ("", "None") else t for t in named.text.split("|"))
        except (httpx.HTTPError, ValueError):
            return None, None  # the page works without them; asked again next time
        self._named = (state, brand, model)
        return brand, model

    def _watch(self, parts: dict[str, dict[str, Any]], page: Dishwasher) -> None:
        """Keep the run the machine has just finished, and say how it has been used."""
        if self._washes is None:
            return
        active = str(parts.get("active", {}).get("state"))
        if page.state in ("run", "pause") and active not in ("unknown", "unavailable", "None"):
            # after the run the machine no longer says which program it was
            self._running = (active, page.energy, page.water)
        counter = parts.get("starts", {})
        attrs = counter.get("attributes") or {}
        with contextlib.suppress(KeyError, TypeError, ValueError):
            start = datetime.fromisoformat(attrs["Last Start"])
            end = datetime.fromisoformat(attrs["Last End"])
            if end > start and end != self._kept:
                seen = self._running or (page.selected, page.energy, page.water)
                self._washes.record(start, end, *seen)
                self._kept, self._running = end, None
        starts = None
        with contextlib.suppress(TypeError, ValueError):
            starts = int(float(counter.get("state")))  # type: ignore[arg-type]
        page.stats = self._washes.stats(self._now(), starts)
        if page.stats.favourite:
            page.stats.favourite = _label(page.stats.favourite)

    async def refill(self, settings: DeviceSettings, pack: int) -> None:
        """A new pack of [pack] tabs: count down from the machine's start counter as it is now."""
        if self._washes is None:
            raise LookupError("no place to keep it")
        counter = await self._client.get(
            f"{settings.ha_url}/api/states/{DISHWASHER['starts'].format(settings.ha_dishwasher)}",
            headers=self._headers(settings),
        )
        counter.raise_for_status()
        self._washes.refill(pack, int(float(counter.json()["state"])))
        self._cache = None

    def clean_coils(self, months: int | None) -> None:
        """The fridge's coils were cleaned today, or with [months] only the interval changes."""
        if self._fridges is None:
            raise LookupError("no place to keep it")
        self._fridges.clean(self._today(), months)
        self._cache = None

    async def number(self, settings: DeviceSettings, entity_id: str, value: int) -> None:
        """Set a number entity. The caller checks the entity and the range."""
        response = await self._client.post(
            f"{settings.ha_url}/api/services/number/set_value",
            headers=self._headers(settings),
            json={"entity_id": entity_id, "value": value},
        )
        response.raise_for_status()
        self._cache = None

    async def media(
        self, settings: DeviceSettings, entity_id: str, action: str, volume: float | None
    ) -> None:
        """Play, skip or set the volume. The caller checks the entity is a chosen media player."""
        data: dict[str, Any] = {"entity_id": entity_id}
        if action == "volume":
            service, data["volume_level"] = "volume_set", volume
        else:
            service = MEDIA[action]
        response = await self._client.post(
            f"{settings.ha_url}/api/services/media_player/{service}",
            headers=self._headers(settings),
            json=data,
        )
        response.raise_for_status()
        self._cache = None

    async def add_items(self, settings: DeviceSettings, items: list[str]) -> None:
        """Put each item on the chosen shopping list. The caller checks one is chosen."""
        for item in items:
            response = await self._client.post(
                f"{settings.ha_url}/api/services/todo/add_item",
                headers=self._headers(settings),
                json={"entity_id": settings.ha_shopping, "item": item},
            )
            response.raise_for_status()
        self._cache = None

    async def image(self, settings: DeviceSettings, entity_id: str) -> tuple[bytes, str]:
        """The camera's current picture and its content type."""
        response = await self._client.get(
            f"{settings.ha_url}/api/camera_proxy/{entity_id}", headers=self._headers(settings)
        )
        response.raise_for_status()
        return response.content, response.headers.get("content-type", "image/jpeg")

    async def press(self, settings: DeviceSettings, entity_id: str) -> None:
        """Call the fixed service of the entity's domain. The caller checks the entity is chosen."""
        domain, service = PRESS[entity_id.split(".", 1)[0]]
        response = await self._client.post(
            f"{settings.ha_url}/api/services/{domain}/{service}",
            headers=self._headers(settings),
            json={"entity_id": entity_id},
        )
        response.raise_for_status()
        self._cache = None

    async def select(self, settings: DeviceSettings, entity_id: str, option: str) -> None:
        """Choose one option of a select, e.g. the dishwasher's program."""
        response = await self._client.post(
            f"{settings.ha_url}/api/services/{entity_id.split('.', 1)[0]}/select_option",
            headers=self._headers(settings),
            json={"entity_id": entity_id, "option": option},
        )
        response.raise_for_status()
        self._cache = None

    async def notify(
        self, service: str, title: str, message: str, settings: DeviceSettings
    ) -> None:
        """A push message through a notify service, e.g. notify.mobile_app_iphone."""
        domain, name = service.split(".", 1)
        response = await self._client.post(
            f"{settings.ha_url}/api/services/{domain}/{name}",
            headers=self._headers(settings),
            json={"title": title, "message": message},
        )
        response.raise_for_status()

    async def entities(self, settings: DeviceSettings) -> list[EntityOption]:
        """Everything that can be shown, for the picker in the settings."""
        response = await self._client.get(
            f"{settings.ha_url}/api/states", headers=self._headers(settings)
        )
        response.raise_for_status()
        options = [
            EntityOption(
                entity_id=e["entity_id"],
                name=str((e.get("attributes") or {}).get("friendly_name") or e["entity_id"]),
            )
            for e in response.json()
            if e["entity_id"].split(".", 1)[0] in SHOWN_DOMAINS
        ]
        return sorted(options, key=lambda o: (o.entity_id.split(".", 1)[0], o.name.lower()))
