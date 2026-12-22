"""State and control of the cooker over the serial bridge (reader and `CookerControl` in one).

Every exchange with the MCU goes through one lock, so the 1 s status poll and commands never
interleave on the wire. The MCU does not answer while it locks the lid (3–10 s after a start);
during that window the last known state is reported instead of "unreachable".

Presence (hard rule) is established by the caller, see `opencook.api.control`; the device limits
are enforced again in the profile builder no matter what the caller sends.
"""

from __future__ import annotations

import asyncio
import dataclasses
import threading
import time
from collections.abc import Callable
from datetime import UTC, datetime

from opencook.drivers.base import ControlError, CookerState, Job, RunChange
from opencook.drivers.c3os_serial.protocol import (
    ClampError,
    DeviceStatus,
    Phase,
    build_keep_warm_profile,
    build_program,
)
from opencook.drivers.c3os_serial.transport import ProtocolError, SerialTransport, TransportError

STANDBY, COOKING, KEEP_WARM, PAUSED, ERROR, LOCKING, TURBO, FINISHED = 0, 1, 2, 3, 8, 9, 10, 11
# Same label vocabulary as the miIO driver, so history, cook mode and Home Assistant agree.
LABELS = {
    STANDBY: "Standby",
    COOKING: "Cooking",
    KEEP_WARM: "Cooking",
    PAUSED: "Paused",
    ERROR: "Error",
    LOCKING: "Locking",
    TURBO: "Turbo",
    FINISHED: "Complete",
}
SILENCE_GRACE_S = 15.0  # lid lock: the MCU is silent for up to ~10 s after START / PROCEED
STOP_RETRY_S = 12.0
MANUAL_NAME = "Manuell"
# Kneading in reverse, 3 s on in every 6 s: the blunt side of the blades pushes the dough. The stock
# programme (speed type 5) runs mostly forward and cuts it. The kinds of dough are up to the app.
KNEAD_LEVEL, _KNEAD_CYCLE, _KNEAD_RATIO = 9, 6, 3
_IO_ERRORS = (TransportError, ProtocolError, OSError, ValueError)


def _phases(job: Job) -> list[Phase]:
    if job.mode == "knead":
        return [
            Phase(
                job.duration_s,
                speed_level=KNEAD_LEVEL,
                reverse=True,
                motor_cycle=_KNEAD_CYCLE,
                motor_ratio=_KNEAD_RATIO,
            )
        ]
    return [Phase(job.duration_s, job.temp_c or None, job.speed_level or None, job.reverse)]


class SerialCooker:
    def __init__(
        self,
        host: str = "127.0.0.1",
        port: int = 5200,
        *,
        timeout: float = 2.0,
        transport: SerialTransport | None = None,
    ) -> None:
        self._t = transport or SerialTransport(host, port, timeout)
        self._lock = threading.Lock()
        self._job: Job | None = None
        self._last: DeviceStatus | None = None
        self._quiet_until = 0.0

    @property
    def job(self) -> Job | None:
        return self._job

    # -- reading ---------------------------------------------------------------------------
    async def read_state(self) -> CookerState:
        return await asyncio.to_thread(self._read)

    def _read(self) -> CookerState:
        now = datetime.now(UTC)
        with self._lock:
            try:
                self._last = self._t.poll_status()
            except TransportError:
                if self._last is None or time.monotonic() > self._quiet_until:
                    self._t.close()  # reconnect on the next poll
                    self._last = None
                    return CookerState(reachable=False, updated_at=now)
                # Silent while it locks the lid: keep the last readings, report "locking".
                return self._state(
                    dataclasses.replace(self._last, status=LOCKING, error_code=0), now
                )
            except (ProtocolError, OSError, ValueError):
                self._t.close()
                self._last = None
                return CookerState(reachable=False, updated_at=now)
            status = self._last
            if status.status == STANDBY and time.monotonic() > self._quiet_until:
                self._job = None  # ended or stopped on the device
            return self._state(status, now)

    def _state(self, s: DeviceStatus, now: datetime) -> CookerState:
        job = self._job
        running = s.status in (COOKING, KEEP_WARM, PAUSED, LOCKING)
        remaining = None
        if job is not None and running:
            # `duration` counts the elapsed seconds of the phase (and restarts after a change).
            remaining = max(0, job.duration_s - s.duration_s)
        return CookerState(
            reachable=True,
            updated_at=now,
            status=COOKING if s.status == KEEP_WARM else s.status,
            status_label=LABELS.get(s.status, s.status_label),
            remaining_s=remaining,
            fault=s.error_code or None,
            cook_type=0 if job is not None else None,
            cook_name=(job.name or MANUAL_NAME) if job is not None else None,
            raw={
                "weight_g": s.weight_g,
                "temp_c": s.temp_c,
                "motor_rpm": s.motor_rpm,
                "motor_dir": s.motor_status,
                "heating": s.ih_gear > 0,
                "elapsed_s": s.duration_s,
                "job": job.model_dump() if job is not None else None,
            },
        )

    # -- control (blocking; call via asyncio.to_thread) -----------------------------------
    def _do(self, action: str, fn: Callable[..., None], *args: object, **kwargs: object) -> None:
        try:
            fn(*args, **kwargs)
        except ClampError as err:
            raise ControlError(str(err)) from err
        except _IO_ERRORS as err:
            self._t.close()
            raise ControlError(f"{action}: Gerät antwortet nicht ({err})") from err

    def check(self, job: Job) -> None:
        """Raise if the device limits forbid the job; sends nothing."""
        try:
            if job.mode == "keep_warm":
                build_keep_warm_profile(temp_c=job.temp_c or 70, duration_s=job.duration_s)
            else:
                build_program(_phases(job))
        except ClampError as err:
            raise ControlError(str(err)) from err
        if job.mode == "manual" and not job.temp_c and not job.speed_level:
            raise ControlError("Weder Temperatur noch Stufe gewählt.")

    def start(self, job: Job) -> None:
        self.check(job)
        with self._lock:
            status = self._status("Start")
            if status.error_code:
                raise ControlError(f"Gerät meldet Fehler {status.error_code}.")
            if status.status == FINISHED:
                self._do("Start", self._t.stop)  # acknowledge the finished run first
            elif status.status != STANDBY:
                raise ControlError("Das Gerät läuft bereits.")
            if job.mode == "keep_warm":
                self._do(
                    "Start",
                    self._t.start_keep_warm,
                    temp_c=job.temp_c or 70,
                    duration_s=job.duration_s,
                    confirmed=True,
                )
            else:
                self._do("Start", self._t.start_program, _phases(job), confirmed=True)
            self._job = job
            self._expect_silence()

    def stop(self) -> None:
        """Stop is never refused: retried while the MCU is silent (lid lock)."""
        with self._lock:
            deadline = time.monotonic() + STOP_RETRY_S
            while True:
                try:
                    self._t.stop()
                    break
                except _IO_ERRORS as err:
                    self._t.close()
                    if time.monotonic() > deadline:
                        raise ControlError(f"Stopp: Gerät antwortet nicht ({err})") from err
                    time.sleep(0.5)
            self._job = None
            self._quiet_until = 0.0

    def pause(self) -> None:
        with self._lock:
            self._do("Pause", self._t.pause)

    def resume(self) -> None:
        with self._lock:
            if self._job is None:
                raise ControlError("Es gibt keinen pausierten Lauf von OpenCook.")
            self._do("Fortsetzen", self._t.proceed, confirmed=True)
            self._expect_silence()

    def tare(self) -> None:
        with self._lock:
            self._do("Tara", self._t.clear_weight)
            # Live: the first tare is sometimes ignored → verify once and repeat.
            if abs(self._status("Tara").weight_g) > 2:
                self._do("Tara", self._t.clear_weight)

    def adjust(self, change: RunChange) -> None:
        with self._lock:
            job = self._job
            if job is None:
                raise ControlError("Es läuft kein von OpenCook gestarteter Lauf.")
            if job.mode != "manual":
                others = (change.temp_c, change.speed_level, change.reverse)
                if change.duration_s is None or any(v is not None for v in others):
                    raise ControlError("In diesem Programm lässt sich nur die Dauer ändern.")
            update: dict[str, object] = {}
            speed = job.speed_level or 0 if change.speed_level is None else change.speed_level
            reverse = job.reverse if change.reverse is None else change.reverse
            turn = (speed, reverse) != (job.speed_level or 0, job.reverse)
            # Hotter and slower in one go: slow down first, or the limit refuses the heat.
            slower = turn and speed < (job.speed_level or 0)

            def set_speed() -> None:
                self._do("Stufe", self._t.set_run_speed, speed, reverse=reverse, confirmed=True)
                update.update(speed_level=speed or None, reverse=reverse)

            if slower:
                set_speed()
            if change.temp_c is not None and change.temp_c != (job.temp_c or 0):
                self._do("Temperatur", self._t.set_run_temp, change.temp_c, confirmed=True)
                update["temp_c"] = change.temp_c or None
            if turn and not slower:
                set_speed()
            if change.duration_s is not None:
                self._do("Dauer", self._t.set_run_duration, change.duration_s, confirmed=True)
                update["duration_s"] = change.duration_s
            self._job = job.model_copy(update=update)

    def close(self) -> None:
        with self._lock:
            self._t.close()

    def _status(self, action: str) -> DeviceStatus:
        try:
            return self._t.poll_status()
        except _IO_ERRORS as err:
            self._t.close()
            raise ControlError(f"{action}: Gerät antwortet nicht ({err})") from err

    def _expect_silence(self) -> None:
        self._quiet_until = time.monotonic() + SILENCE_GRACE_S
