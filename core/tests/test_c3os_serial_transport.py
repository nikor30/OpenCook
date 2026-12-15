"""SerialTransport gegen den C3osSimulator – der komplette Byte-Pfad über einen echten Socket."""

from __future__ import annotations

import asyncio
from collections.abc import Iterator

import pytest

from opencook.drivers.c3os_serial.protocol import ClampError
from opencook.drivers.c3os_serial.reader import C3osSerialReader
from opencook.drivers.c3os_serial.simulator import C3osSimulator
from opencook.drivers.c3os_serial.transport import (
    PresenceRequired,
    SerialTransport,
)


@pytest.fixture
def sim() -> Iterator[C3osSimulator]:
    with C3osSimulator() as s:
        yield s


def test_poll_status_over_socket(sim: C3osSimulator) -> None:
    sim.set_status_code(1)
    sim.set_weight(742)
    sim.set_raw_temp(77)  # -> gerundet 75
    sim.set_motor_rpm(900)
    with SerialTransport(port=sim.port) as t:
        status = t.poll_status()
    assert status.status_label == "cooking"
    assert status.weight_g == 742
    assert status.temp_c == 75
    assert status.motor_rpm == 900


def test_clear_weight_tares(sim: C3osSimulator) -> None:
    sim.set_weight(500)
    with SerialTransport(port=sim.port) as t:
        t.clear_weight()
        assert t.poll_status().weight_g == 0


def test_rolling_index_wraps(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        indexes = [t._next_index() for _ in range(256)]
    assert indexes[0] == 1 and indexes[253] == 254 and indexes[254] == 1


def test_start_manual_requires_confirmation(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        with pytest.raises(PresenceRequired):
            t.start_manual(duration_s=60, temp_c=90, confirmed=False)
        assert t.poll_status().status_label == "standby"  # nichts gesendet


def test_start_manual_confirmed_starts_cooking(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        t.start_manual(duration_s=300, temp_c=90, speed_level=3, confirmed=True)
        assert t.poll_status().status_label == "cooking"


def test_unsafe_recipe_never_reaches_the_wire(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        with pytest.raises(ClampError):
            t.start_manual(duration_s=60, temp_c=200, confirmed=True)
        assert t.poll_status().status_label == "standby"  # Clamp vor dem Senden


def test_stop(sim: C3osSimulator) -> None:
    sim.set_status_code(1)
    with SerialTransport(port=sim.port) as t:
        t.stop()
        assert t.poll_status().status_label == "standby"


def test_reader_maps_state(sim: C3osSimulator) -> None:
    sim.set_status_code(1)
    sim.set_weight(250)
    with SerialTransport(port=sim.port) as t:
        reader = C3osSerialReader(t)
        state = asyncio.run(reader.read_state())
    assert state.reachable is True
    assert state.status_label == "cooking"
    assert state.raw["weight_g"] == 250


def test_reader_unreachable_when_no_server() -> None:
    sim = C3osSimulator()
    sim.start()
    port = sim.port
    sim.stop()  # Port jetzt frei -> Verbindung wird abgelehnt
    reader = C3osSerialReader(SerialTransport(port=port, timeout=0.3))
    state = asyncio.run(reader.read_state())
    assert state.reachable is False
