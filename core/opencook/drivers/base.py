"""Driver-neutral types: the state every driver reports and the control a driver may offer."""

from __future__ import annotations

from datetime import datetime
from typing import Any, Literal, Protocol, runtime_checkable

from pydantic import BaseModel, Field


class CookerState(BaseModel):
    reachable: bool
    updated_at: datetime
    status: int | None = None
    status_label: str | None = None
    mode: int | None = None
    mode_label: str | None = None
    remaining_s: int | None = None
    fault: int | None = None
    cook_id: int | None = None
    cook_type: int | None = None
    cook_type_label: str | None = None
    cook_name: str | None = None
    raw: dict[str, Any] = {}


class CookerReader(Protocol):
    """Read-only view of a cooker; it cannot change anything on the device."""

    async def read_state(self) -> CookerState: ...


class Job(BaseModel):
    """One run on the cooker, in OpenCook units (seconds, °C, speed level 0–20)."""

    # keep_warm and knead are the stock app's programmes (docs/protocol/c3os-serial-ttyS2.md).
    mode: Literal["manual", "keep_warm", "knead"] = "manual"
    duration_s: int = Field(gt=0, le=24 * 3600)
    temp_c: int | None = Field(default=None, ge=0, le=150)
    speed_level: int | None = Field(default=None, ge=0, le=20)
    reverse: bool = False
    name: str | None = Field(default=None, max_length=80)


class RunChange(BaseModel):
    """Changes to the running job; missing fields stay as they are."""

    duration_s: int | None = Field(default=None, gt=0, le=24 * 3600)
    temp_c: int | None = Field(default=None, ge=0, le=150)
    speed_level: int | None = Field(default=None, ge=0, le=20)
    reverse: bool | None = None


class ControlError(Exception):
    """The cooker refused or could not carry out a command; the message is shown to the user."""


@runtime_checkable
class CookerControl(Protocol):
    """Actuating side of a driver. Callers must have established presence before anything that
    starts or raises heat or the blade (hard rule); the driver still enforces the device limits."""

    @property
    def job(self) -> Job | None: ...
    def check(self, job: Job) -> None: ...
    def start(self, job: Job) -> None: ...
    def stop(self) -> None: ...
    def pause(self) -> None: ...
    def resume(self) -> None: ...
    def tare(self) -> None: ...
    def adjust(self, change: RunChange) -> None: ...
