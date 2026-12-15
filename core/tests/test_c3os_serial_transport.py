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
    assert indexes[0] == 1
    assert indexes[253] == 254
    assert indexes[254] == 1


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


# -- Laufzeit-Befehle (Pause/Fortsetzen, Live-Änderung, Turbo) --------------------------------
from opencook.drivers.c3os_serial.protocol import (  # noqa: E402
    CookProfile,
    MethodCode,
    build_turbo_profile,
)
from opencook.drivers.c3os_serial.transport import ProtocolError  # noqa: E402


def _sent(sim: C3osSimulator, method: int) -> bytes:
    return [d for m, d in sim.commands if m == method][-1]


def test_pause_and_proceed_resend_run_values(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        t.start_manual(duration_s=90, temp_c=40, speed_level=2, confirmed=True)
        t.pause()
        assert t.poll_status().status_label == "pause"
        t.proceed(confirmed=True)
        assert t.poll_status().status_label == "cooking"
    # [Dauer 1:30 → 1, 30][40 °C][vorwärts][Stufe 2 → roh 10]
    assert _sent(sim, MethodCode.PROCEED_COOK_SET) == bytes((1, 30, 40, 1, 10))


def test_run_setters_encode_payloads(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        t.start_manual(duration_s=60, temp_c=50, speed_level=2, confirmed=True)
        t.set_run_temp(60, confirmed=True)
        t.set_run_speed(4, reverse=True, confirmed=True)
        t.set_run_duration(125, confirmed=True)
    assert _sent(sim, MethodCode.RUN_COOK_TEMP_SET) == bytes((60,))
    assert _sent(sim, MethodCode.RUN_COOK_SPEED_SET) == bytes((2, 20))  # rückwärts, roh 20
    assert _sent(sim, MethodCode.RUN_COOK_DURATION_SET) == bytes((2, 5))


def test_run_changes_are_clamped_against_the_running_values(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        t.start_manual(duration_s=60, temp_c=100, speed_level=4, confirmed=True)
        with pytest.raises(ClampError):
            t.set_run_speed(10, confirmed=True)  # heiß → max. Stufe 6
        with pytest.raises(ClampError):
            t.set_run_temp(160, confirmed=True)
        with pytest.raises(ClampError):
            t.turbo(confirmed=True)  # Sollwert über 80 °C
    assert MethodCode.RUN_COOK_SPEED_SET not in [m for m, _ in sim.commands]
    assert MethodCode.RUN_COOK_STRONG_SET not in [m for m, _ in sim.commands]


def test_turbo_is_strong_then_a_120_burst_and_refused_when_hot(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        sim.set_raw_temp(90)  # Topf noch heiß von vorher
        with pytest.raises(ClampError):
            t.turbo(confirmed=True)
        assert sim.commands == []
        sim.set_raw_temp(30)
        t.turbo(confirmed=True)
        t.stop_turbo()
    methods = [m for m, _ in sim.commands]
    assert methods == [
        MethodCode.RUN_COOK_STRONG_SET,
        MethodCode.START_COOK_SET,
        MethodCode.STOP_COOK_STRONG_SET,
    ]
    burst = CookProfile.from_bytes(sim.commands[1][1])
    assert burst.get_phase_speed(0) == 120
    assert burst.get_phase_duration(0) == 2
    assert burst.get_phase_temp(0) == 0


def test_turbo_burst_is_at_most_two_seconds() -> None:
    with pytest.raises(ClampError):
        build_turbo_profile(5)


def test_run_actions_need_presence_and_an_own_run(sim: C3osSimulator) -> None:
    with SerialTransport(port=sim.port) as t:
        with pytest.raises(ProtocolError):
            t.proceed(confirmed=True)  # kein Lauf von uns
        t.start_manual(duration_s=10, speed_level=2, confirmed=True)
        for action in (t.proceed, t.turbo, lambda **kw: t.set_run_speed(2, **kw)):
            with pytest.raises(PresenceRequired):
                action()
        t.stop()
        with pytest.raises(ProtocolError):
            t.set_run_temp(50, confirmed=True)  # nach Stopp vergessen


def test_turbo_gives_up_and_disarms_if_strong_is_never_reached(sim: C3osSimulator) -> None:
    sim.set_status_code(9)  # check_cover: Deckel verriegelt nicht
    with SerialTransport(port=sim.port) as t:
        sim_strong = sim._reply  # STRONG soll im Simulator hier nichts bewirken

        def no_strong(index: int, method: int, data: bytes) -> bytes:
            if method == MethodCode.RUN_COOK_STRONG_SET:
                sim.commands.append((method, data))
                return sim._ack(index)
            return sim_strong(index, method, data)

        sim._reply = no_strong  # type: ignore[method-assign]
        with pytest.raises(ProtocolError):
            t.turbo(confirmed=True, strong_timeout_s=0.5)
    methods = [m for m, _ in sim.commands]
    assert MethodCode.START_COOK_SET not in methods
    assert methods[-1] == MethodCode.STOP_COOK_STRONG_SET


def test_program_needs_presence_and_clamps_live_changes_against_the_hottest_phase(
    sim: C3osSimulator,
) -> None:
    from opencook.drivers.c3os_serial import Phase

    phases = [Phase(60, temp_c=50, speed_level=2), Phase(60, temp_c=100, speed_level=1)]
    with SerialTransport(port=sim.port) as t:
        with pytest.raises(PresenceRequired):
            t.start_program(phases)
        t.start_program(phases, confirmed=True)
        with pytest.raises(ClampError):
            t.set_run_speed(10, confirmed=True)  # Programm wird noch 100 °C heiß
    assert [m for m, _ in sim.commands] == [MethodCode.START_COOK_SET]


def test_keep_warm_is_a_flagged_single_phase_profile_within_app_limits(sim: C3osSimulator) -> None:
    from opencook.drivers.c3os_serial.protocol import build_keep_warm_profile

    with SerialTransport(port=sim.port) as t:
        with pytest.raises(PresenceRequired):
            t.start_keep_warm()
        t.start_keep_warm(temp_c=70, duration_s=600, confirmed=True)
    blob = _sent(sim, MethodCode.START_COOK_SET)
    p = CookProfile.from_bytes(blob)
    assert blob[7] == 0x01  # Warmhalte-Flag statt 0x81
    assert (p.phase_count(), p.get_phase_temp(0), p.get_phase_speed(0)) == (1, 70, 0)
    assert p.get_phase_duration(0) == 600
    for bad in ({"temp_c": 90}, {"temp_c": 50}, {"duration_s": 12 * 3600 + 1}):
        with pytest.raises(ClampError):
            build_keep_warm_profile(**bad)
