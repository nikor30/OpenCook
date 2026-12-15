"""Local control of the cooker, and the rule that keeps it safe to offer remotely.

Hard rule: heat and blade only start when someone is at the device. So anything that starts or
raises heat or the blade is carried out right away only when the request comes from the cooker's
own screen (the panel). From anywhere else – a phone, Home Assistant – it becomes a pending
request that the panel shows and a person there confirms. Stopping, pausing, taring and turning
things down never need confirmation.
"""

from __future__ import annotations

import asyncio
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from typing import Literal

from fastapi import APIRouter, HTTPException, Request, Response
from pydantic import BaseModel, Field

from opencook.drivers.base import ControlError, CookerControl, Job, RunChange

PENDING_TTL = timedelta(seconds=120)
MESSAGE_MAX_S = 600


class Pending(BaseModel):
    action: Literal["start", "resume", "adjust"]
    job: Job | None = None
    change: RunChange | None = None
    source: str
    expires_at: datetime


class Message(BaseModel):
    title: str | None = Field(default=None, max_length=60)
    text: str = Field(min_length=1, max_length=240)
    duration_s: int = Field(default=30, ge=3, le=MESSAGE_MAX_S)


class ShownMessage(BaseModel):
    id: int
    title: str | None
    text: str
    expires_at: datetime


class ControlView(BaseModel):
    available: bool  # a driver that can control the cooker is configured
    panel: bool  # this client is the cooker's own screen
    job: Job | None
    pending: Pending | None
    message: ShownMessage | None


class StartRequest(Job):
    source: str = Field(default="Fernzugriff", max_length=40)


class ChangeRequest(RunChange):
    source: str = Field(default="Fernzugriff", max_length=40)


def raises(change: RunChange, job: Job) -> bool:
    """Whether the change turns heat or blade up, reverses it, or keeps it running longer."""
    return (
        (change.temp_c is not None and change.temp_c > (job.temp_c or 0))
        or (change.speed_level is not None and change.speed_level > (job.speed_level or 0))
        or (change.reverse is not None and change.reverse != job.reverse)
        or (change.duration_s is not None and change.duration_s > job.duration_s)
    )


def make_router(
    control: Callable[[], CookerControl | None],
    is_panel: Callable[[Request], bool],
    on_change: Callable[[], None],
) -> APIRouter:
    router = APIRouter(prefix="/api/control")
    pending: list[Pending] = []  # at most one
    messages: list[ShownMessage] = []  # at most one
    counter = iter(range(1, 1 << 62))

    def view(request: Request) -> ControlView:
        now = datetime.now(UTC)
        pending[:] = [p for p in pending if p.expires_at > now]
        messages[:] = [m for m in messages if m.expires_at > now]
        driver = control()
        return ControlView(
            available=driver is not None,
            panel=is_panel(request),
            job=driver.job if driver is not None else None,
            pending=pending[0] if pending else None,
            message=messages[0] if messages else None,
        )

    def driver() -> CookerControl:
        found = control()
        if found is None:
            raise HTTPException(409, "Keine lokale Steuerung eingerichtet (serielle Brücke fehlt).")
        return found

    async def run(fn: Callable[..., None], *args: object) -> None:
        try:
            await asyncio.to_thread(fn, *args)
        except ControlError as err:
            raise HTTPException(409, str(err)) from err
        finally:
            on_change()

    def ask(request: Pending, response: Response) -> None:
        pending[:] = [request]
        response.status_code = 202

    async def carry_out(request: Pending) -> None:
        cooker = driver()
        if request.action == "start" and request.job is not None:
            await run(cooker.start, request.job)
        elif request.action == "adjust" and request.change is not None:
            await run(cooker.adjust, request.change)
        elif request.action == "resume":
            await run(cooker.resume)

    def expiry() -> datetime:
        return datetime.now(UTC) + PENDING_TTL

    @router.get("")
    async def get_control(request: Request) -> ControlView:
        return view(request)

    @router.post("/start")
    async def start(body: StartRequest, request: Request, response: Response) -> ControlView:
        """Start a job. From the panel it starts; from elsewhere it waits for the panel (202)."""
        job = Job.model_validate(body.model_dump(exclude={"source"}))
        try:
            driver().check(job)
        except ControlError as err:
            raise HTTPException(422, str(err)) from err
        wanted = Pending(action="start", job=job, source=body.source, expires_at=expiry())
        if is_panel(request):
            pending.clear()
            await carry_out(wanted)
        else:
            ask(wanted, response)
        return view(request)

    @router.post("/resume")
    async def resume(request: Request, response: Response) -> ControlView:
        wanted = Pending(action="resume", source="Fernzugriff", expires_at=expiry())
        if is_panel(request):
            await carry_out(wanted)
        else:
            driver()
            ask(wanted, response)
        return view(request)

    @router.put("/run")
    async def change_run(body: ChangeRequest, request: Request, response: Response) -> ControlView:
        """Change the running job. Turning things up from elsewhere waits for the panel (202)."""
        change = RunChange.model_validate(body.model_dump(exclude={"source"}, exclude_none=True))
        job = driver().job
        if job is None:
            raise HTTPException(409, "Es läuft kein von OpenCook gestarteter Lauf.")
        wanted = Pending(action="adjust", change=change, source=body.source, expires_at=expiry())
        if is_panel(request) or not raises(change, job):
            await carry_out(wanted)
        else:
            ask(wanted, response)
        return view(request)

    @router.post("/confirm")
    async def confirm(request: Request) -> ControlView:
        """Carry out the pending request. Only the cooker's own screen may do this."""
        if not is_panel(request):
            raise HTTPException(403, "Bestätigen geht nur am Gerät.")
        if not view(request).pending:
            raise HTTPException(404, "Es gibt nichts zu bestätigen.")
        await carry_out(pending.pop())
        return view(request)

    @router.delete("/pending")
    async def reject(request: Request) -> ControlView:
        pending.clear()
        return view(request)

    @router.post("/stop")
    async def stop(request: Request) -> ControlView:
        pending.clear()
        await run(driver().stop)
        return view(request)

    @router.post("/pause")
    async def pause(request: Request) -> ControlView:
        await run(driver().pause)
        return view(request)

    @router.post("/tare")
    async def tare(request: Request) -> ControlView:
        await run(driver().tare)
        return view(request)

    @router.post("/message")
    async def show_message(body: Message, request: Request) -> ControlView:
        """Show a notice on the panel (for Home Assistant automations)."""
        messages[:] = [
            ShownMessage(
                id=next(counter),
                title=body.title,
                text=body.text,
                expires_at=datetime.now(UTC) + timedelta(seconds=body.duration_s),
            )
        ]
        return view(request)

    @router.delete("/message")
    async def dismiss_message(request: Request) -> ControlView:
        messages.clear()
        return view(request)

    return router
