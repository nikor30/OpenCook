"""The fridge's page: what Home Assistant knows, how it is used, and when its coils are due.

The fridge counts energy and door openings from 0 again whenever it reconnects, so the core keeps
the steps between two readings and adds them up per day. Times are kept in UTC, days are local.
"""

from __future__ import annotations

import contextlib
from datetime import UTC, date, datetime, timedelta
from typing import Any, Literal

from pydantic import BaseModel
from sqlalchemy import Engine
from sqlmodel import Field, Session, SQLModel, select

# Part → entity, with the device's prefix (setting ha_fridge) in place of {}.
FRIDGE = {
    "fridge": "number.{}_solltemperatur",
    "freezer": "number.{}_gefrierfach_solltemperatur",
    "express_cool": "switch.{}_express_fridge",
    "express_freeze": "switch.{}_express_mode",
    "lock": "binary_sensor.{}_display_lock",
    "learner": "switch.{}_smart_learner",
    "air": "select.{}_fresh_air_filter",
    "door": "binary_sensor.{}_door_open",
    "fridge_door": "binary_sensor.{}_fridge_door",
    "freezer_door": "binary_sensor.{}_freezer_door",
    "energy": "sensor.{}_energy",
    "openings": "sensor.{}_door_openings",
    "open_time": "sensor.{}_door_open_time",
    "wifi": "sensor.{}_wifi_signal",
    "diagnose": "button.{}_diagnose",
    "checked": "sensor.{}_checked",
    "diagnosis": "sensor.{}_diagnosis",
}
SWITCHES = ("express_cool", "express_freeze", "learner")
COUNTERS = ("energy", "openings", "open_time")
CLEAN_MONTHS = (3, 6, 12)
DOOR_LONG_S = 60  # open longer than this is worth a word
WEAK_DBM = -75


class FridgeDayRow(SQLModel, table=True):
    __tablename__ = "fridge_day"

    day: date = Field(primary_key=True)
    energy: int = 0  # Wh
    openings: int = 0
    open_time: int = 0  # seconds


class FridgeCareRow(SQLModel, table=True):
    """One row: the last readings of the counters, and the cleaning of the coils."""

    __tablename__ = "fridge_care"

    id: int = Field(default=1, primary_key=True)
    energy: int | None = None
    openings: int | None = None
    open_time: int | None = None
    cleaned: date | None = None
    started: date | None = None  # what the interval counts from: the cleaning, or setting the timer
    # LG asks for it once or twice a year, Whirlpool every 3 to 6 months with pets in the house.
    months: int = 6


class Check(BaseModel):
    name: str
    text: str
    level: Literal["ok", "hint", "bad"] = "ok"


class FridgeStats(BaseModel):
    today_wh: int = 0
    today_openings: int = 0
    today_open_s: int = 0
    days: int = 0  # full days watched, at most 30
    day_wh: int | None = None  # average of those days
    day_openings: int | None = None


class Coils(BaseModel):
    months: int
    cleaned: date | None = None  # None: nobody has said yet
    due: date | None = None  # None: the timer is not set
    due_in: int | None = None  # days, negative once it is late
    total: int | None = None  # days of the whole interval


class Fridge(BaseModel):
    fridge: int | None = None  # °C asked for; the fridge does not tell what it measures
    freezer: int | None = None
    fridge_range: tuple[int, int] = (1, 7)
    freezer_range: tuple[int, int] = (-23, -15)
    switches: dict[str, bool] = {}  # only those the fridge reports
    locked: bool = False  # its own buttons; it ignores a change from outside
    air: str | None = None
    air_modes: list[str] = []
    door_open: bool = False
    doors: list[str] = []  # which ones, when the fridge says so: "fridge", "freezer"
    open_since: datetime | None = None
    checked: datetime | None = None  # when it last answered a question
    diagnosis: str | None = None  # LG's own answer, its meaning is not known
    checks: list[Check] = []
    coils: Coils | None = None
    stats: FridgeStats | None = None


def add_months(day: date, months: int) -> date:
    """The same day [months] later, or the last one of a shorter month."""
    year, month = divmod(day.month - 1 + months, 12)
    first = date(day.year + year, month + 1, 1)
    last = (first + timedelta(days=31)).replace(day=1) - timedelta(days=1)
    return first.replace(day=min(day.day, last.day))


class FridgeStore:
    def __init__(self, engine: Engine) -> None:
        self._engine = engine
        SQLModel.metadata.create_all(engine)

    def count(self, today: date, readings: dict[str, int | None]) -> None:
        """Add what the counters have gained since the last reading to [today]."""
        with Session(self._engine) as db:
            care = db.get(FridgeCareRow, 1) or FridgeCareRow()
            row = db.get(FridgeDayRow, today) or FridgeDayRow(day=today)
            changed = False
            for name, now in readings.items():
                last = getattr(care, name)
                if now is None or now == last:
                    continue
                changed = True
                if last is not None:  # the very first reading only says where to start
                    gain = now - last if now > last else now
                    setattr(row, name, getattr(row, name) + gain)
                setattr(care, name, now)
            if changed:
                db.add(care)
                db.add(row)
                db.commit()

    def clean(self, today: date, months: int | None) -> None:
        """Cleaned [today]; with [months] only the interval changes, or the timer starts."""
        with Session(self._engine) as db:
            care = db.get(FridgeCareRow, 1) or FridgeCareRow()
            if months:
                care.months, care.started = months, care.started or today
            else:
                care.cleaned = care.started = today
            db.add(care)
            db.commit()

    def coils(self, today: date) -> Coils:
        with Session(self._engine) as db:
            care = db.get(FridgeCareRow, 1) or FridgeCareRow()
        due = add_months(care.started, care.months) if care.started else None
        left = (due - today).days if due else None
        total = (due - care.started).days if due and care.started else None
        return Coils(months=care.months, cleaned=care.cleaned, due=due, due_in=left, total=total)

    def stats(self, today: date) -> FridgeStats:
        with Session(self._engine) as db:
            rows = db.exec(
                select(FridgeDayRow).where(FridgeDayRow.day >= today - timedelta(days=30))
            ).all()
        out = FridgeStats()
        past = sorted((r for r in rows if r.day < today), key=lambda r: r.day)
        for now in (r for r in rows if r.day == today):
            out.today_wh, out.today_openings = now.energy, now.openings
            out.today_open_s = now.open_time
        full = past[1:]  # the first day was only watched from some hour on
        if full:
            out.days = len(full)
            out.day_wh = round(sum(r.energy for r in full) / len(full))
            out.day_openings = round(sum(r.openings for r in full) / len(full))
        return out


def fridge_entities(prefix: str) -> dict[str, str]:
    """Part → entity id of the fridge with this prefix; empty when none is set."""
    return {part: entity.format(prefix) for part, entity in FRIDGE.items()} if prefix else {}


def _moment(text: object) -> datetime | None:
    with contextlib.suppress(ValueError, TypeError):
        moment = datetime.fromisoformat(str(text))
        return moment if moment.tzinfo else moment.replace(tzinfo=UTC)
    return None


def _checks(page: Fridge, wifi: int | None, now: datetime) -> list[Check]:
    """What can be told from here. The fridge's own fault codes are on its display."""
    out = [Check(name="Verbindung", text="Antwortet")]
    if wifi is not None:
        weak = wifi < WEAK_DBM
        out.append(
            Check(
                name="WLAN",
                text=f"{'Schwach' if weak else 'Gut'} ({wifi} dBm)",
                level="hint" if weak else "ok",
            )
        )
    open_s = (now - page.open_since).total_seconds() if page.door_open and page.open_since else 0
    if not page.door_open:
        out.append(Check(name="Türen", text="Geschlossen"))
    elif open_s < DOOR_LONG_S:
        out.append(Check(name="Türen", text="Gerade offen", level="hint"))
    else:
        out.append(Check(name="Türen", text=f"Seit {round(open_s / 60)} min offen", level="bad"))
    # 7 °C is the most food safety allows, 5 °C the usual advice; -18 °C keeps frozen food good.
    if page.fridge is not None:
        good = 2 <= page.fridge <= 5
        text = f"{page.fridge} °C" + ("" if good else ", empfohlen 2 bis 5 °C")
        out.append(Check(name="Kühlen", text=text, level="ok" if good else "hint"))
    if page.freezer is not None:
        good = page.freezer <= -18
        text = f"{page.freezer} °C" + ("" if good else ", empfohlen −18 °C")
        out.append(
            Check(name="Gefrieren", text=text.replace("-", "−"), level="ok" if good else "hint")
        )
    if page.coils:
        left = page.coils.due_in
        if left is None:
            out.append(Check(name="Kühlrippen", text="Timer nicht gestellt", level="hint"))
        elif left <= 0:
            out.append(Check(name="Kühlrippen", text="Reinigung fällig", level="bad"))
        else:
            out.append(Check(name="Kühlrippen", text=f"Noch {left} Tage"))
    return out


def fridge(
    parts: dict[str, dict[str, Any]], store: FridgeStore | None, today: date, now: datetime
) -> Fridge | None:
    """The fridge's page from its Home Assistant states ([parts]: see FRIDGE); None when offline."""

    def state(part: str) -> str | None:
        value = str(parts.get(part, {}).get("state", "unavailable"))
        return None if value in ("unavailable", "unknown") else value

    def whole(part: str) -> int | None:
        with contextlib.suppress(TypeError, ValueError):
            return round(float(state(part)))  # type: ignore[arg-type]
        return None

    def limits(part: str, default: tuple[int, int]) -> tuple[int, int]:
        attrs = parts.get(part, {}).get("attributes") or {}
        with contextlib.suppress(KeyError, TypeError, ValueError):
            return round(float(attrs["min"])), round(float(attrs["max"]))
        return default

    if state("fridge") is None:
        return None
    page = Fridge(
        fridge=whole("fridge"),
        freezer=whole("freezer"),
        fridge_range=limits("fridge", (1, 7)),
        freezer_range=limits("freezer", (-23, -15)),
        switches={p: state(p) == "on" for p in SWITCHES if state(p) is not None},
        locked=state("lock") == "on",
        air=state("air"),
        air_modes=(parts.get("air", {}).get("attributes") or {}).get("options") or [],
        door_open=state("door") == "on",
        doors=[p for p in ("fridge", "freezer") if state(f"{p}_door") == "on"],
        checked=_moment(state("checked")),
        diagnosis=state("diagnosis"),
    )
    if page.door_open:
        page.open_since = _moment(parts["door"].get("last_changed"))
    if store:
        store.count(today, {name: whole(name) for name in COUNTERS})
        page.coils, page.stats = store.coils(today), store.stats(today)
    page.checks = _checks(page, whole("wifi"), now)
    return page
