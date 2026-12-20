"""What the dishwasher has done: one row per finished run, and the tabs left in the box.

The machine reports when its last run began and ended and counts its starts itself; the program
and its forecasts are what the core saw while it ran. Times are kept in UTC.
"""

from __future__ import annotations

from collections import Counter
from datetime import UTC, datetime, timedelta

from pydantic import BaseModel
from sqlalchemy import Engine
from sqlmodel import Field, Session, SQLModel, select


class WashRow(SQLModel, table=True):
    __tablename__ = "dish_run"

    started_at: datetime = Field(primary_key=True)
    ended_at: datetime
    program: str | None = None  # Home Connect's name, e.g. …_program_eco50
    energy: int | None = None  # the machine's forecast in percent
    water: int | None = None


class TabsRow(SQLModel, table=True):
    __tablename__ = "dish_tabs"

    id: int = Field(default=1, primary_key=True)
    pack: int  # tabs in the box when it was filled
    starts: int  # the machine's start counter at that moment


class WashStats(BaseModel):
    starts: int | None = None  # the machine's own count, all its life
    month_runs: int = 0  # the last 30 days, as far as the core has watched
    month_min: int = 0
    favourite: str | None = None  # the program run most often
    favourite_runs: int = 0
    runs: int = 0  # all runs the core has watched
    energy: int | None = None  # average forecast in percent
    water: int | None = None
    last_start: datetime | None = None
    last_min: int | None = None
    tabs_left: int | None = None  # None: nobody has counted a pack in yet
    tabs_pack: int | None = None


def _utc(moment: datetime) -> datetime:
    return moment.astimezone(UTC) if moment.tzinfo else moment.replace(tzinfo=UTC)


class WashStore:
    def __init__(self, engine: Engine) -> None:
        self._engine = engine
        SQLModel.metadata.create_all(engine)

    def record(
        self,
        start: datetime,
        end: datetime,
        program: str | None,
        energy: int | None,
        water: int | None,
    ) -> None:
        """Keep a finished run; a run already kept (same start) stays as it is."""
        with Session(self._engine) as db:
            if db.get(WashRow, _utc(start)) is None:
                db.add(
                    WashRow(
                        started_at=_utc(start),
                        ended_at=_utc(end),
                        program=program,
                        energy=energy,
                        water=water,
                    )
                )
                db.commit()

    def refill(self, pack: int, starts: int) -> None:
        with Session(self._engine) as db:
            db.merge(TabsRow(id=1, pack=pack, starts=starts))
            db.commit()

    def stats(self, now: datetime, starts: int | None) -> WashStats:
        with Session(self._engine) as db:
            rows = sorted(db.exec(select(WashRow)).all(), key=lambda r: _utc(r.started_at))
            tabs = db.get(TabsRow, 1)
        out = WashStats(starts=starts, runs=len(rows))
        month = [r for r in rows if _utc(r.started_at) >= _utc(now) - timedelta(days=30)]
        out.month_runs = len(month)
        out.month_min = round(sum((r.ended_at - r.started_at).total_seconds() for r in month) / 60)
        programs = Counter(r.program for r in rows if r.program)
        if programs:
            out.favourite, out.favourite_runs = programs.most_common(1)[0]
        for part in ("energy", "water"):
            values = [v for r in rows if (v := getattr(r, part)) is not None]
            if values:
                setattr(out, part, round(sum(values) / len(values)))
        if rows:
            last = rows[-1]
            out.last_start = _utc(last.started_at)
            out.last_min = round((last.ended_at - last.started_at).total_seconds() / 60)
        if tabs:
            out.tabs_pack = tabs.pack
            # shortcut: every start counts as one tab, also rinsing only and the care program;
            # count by program once that difference matters.
            out.tabs_left = (
                None if starts is None else max(0, tabs.pack - max(0, starts - tabs.starts))
            )
        return out
