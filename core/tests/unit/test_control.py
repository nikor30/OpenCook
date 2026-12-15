"""Local control over the serial bridge, against the simulator (hard rule: simulator first)."""

from collections.abc import Iterator
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from opencook.api.app import create_app
from opencook.drivers.c3os_serial.protocol import CookProfile, MethodCode
from opencook.drivers.c3os_serial.simulator import C3osSimulator
from opencook.settings import DeviceSettings, SettingsStore

PANEL = "192.0.2.10"  # the cooker's own address; TestClient requests come from "testclient"
JOB = {"duration_s": 90, "temp_c": 60, "speed_level": 4}


@pytest.fixture
def sim() -> Iterator[C3osSimulator]:
    with C3osSimulator() as s:
        yield s


def client(sim: C3osSimulator, tmp_path: Path, *, panel: bool) -> TestClient:
    settings = DeviceSettings(ip=PANEL, serial=f"127.0.0.1:{sim.port}")
    app = create_app(
        settings_store=SettingsStore(tmp_path / "config.json", settings),
        panel_hosts={"testclient"} if panel else None,
    )
    return TestClient(app)


def sent(sim: C3osSimulator) -> list[int]:
    return [method for method, _ in sim.commands]


def test_the_panel_starts_right_away(sim: C3osSimulator, tmp_path: Path) -> None:
    with client(sim, tmp_path, panel=True) as c:
        response = c.post("/api/control/start", json=JOB)
        state = c.get("/api/state").json()

    assert response.status_code == 200
    assert response.json()["job"]["temp_c"] == 60
    profile = CookProfile.from_bytes(sim.commands[-1][1])
    assert (profile.get_phase_temp(0), profile.get_phase_speed(0)) == (60, 20)
    assert state["status_label"] == "Cooking"
    assert state["remaining_s"] == 90
    assert state["raw"]["job"]["duration_s"] == 90


def test_a_remote_start_waits_for_the_panel(sim: C3osSimulator, tmp_path: Path) -> None:
    with client(sim, tmp_path, panel=False) as c:
        response = c.post("/api/control/start", json={**JOB, "source": "Home Assistant"})
        confirm = c.post("/api/control/confirm")

        assert response.status_code == 202
        assert response.json()["pending"]["source"] == "Home Assistant"
        assert confirm.status_code == 403  # confirming is the panel's job
        assert sent(sim) == []  # nothing reached the device

        assert c.delete("/api/control/pending").json()["pending"] is None


def test_the_panel_confirms_a_remote_request(sim: C3osSimulator, tmp_path: Path) -> None:
    store = SettingsStore(
        tmp_path / "config.json", DeviceSettings(ip=PANEL, serial=f"127.0.0.1:{sim.port}")
    )
    hosts: set[str] = set()
    with TestClient(create_app(settings_store=store, panel_hosts=hosts)) as c:
        hosts.add("nobody")  # remote for now
        assert c.post("/api/control/start", json=JOB).status_code == 202
        hosts.add("testclient")  # the same request now comes from the panel
        assert c.post("/api/control/confirm").json()["job"]["duration_s"] == 90

    assert sent(sim) == [MethodCode.START_COOK_SET]


def test_stop_pause_and_tare_work_from_anywhere(sim: C3osSimulator, tmp_path: Path) -> None:
    sim.set_weight(250)
    with client(sim, tmp_path, panel=False) as c:
        codes = [c.post(f"/api/control/{action}").status_code for action in ("tare", "pause")]
        codes.append(c.post("/api/control/stop").status_code)

    assert codes == [200, 200, 200]
    assert sent(sim) == [
        MethodCode.CLEAR_WEIGHT_SET,
        MethodCode.PAUSE_COOK_SET,
        MethodCode.STOP_COOK_SET,
    ]


def test_remote_may_turn_down_but_not_up(sim: C3osSimulator, tmp_path: Path) -> None:
    store = SettingsStore(
        tmp_path / "config.json", DeviceSettings(ip=PANEL, serial=f"127.0.0.1:{sim.port}")
    )
    hosts = {"testclient"}
    with TestClient(create_app(settings_store=store, panel_hosts=hosts)) as c:
        c.post("/api/control/start", json=JOB)
        hosts.clear()  # from here on the client is remote
        down = c.put("/api/control/run", json={"temp_c": 40, "speed_level": 2})
        up = c.put("/api/control/run", json={"temp_c": 90})
        resume = c.post("/api/control/resume")

    assert down.status_code == 200
    assert down.json()["job"] == {**down.json()["job"], "temp_c": 40, "speed_level": 2}
    assert (up.status_code, resume.status_code) == (202, 202)
    assert resume.json()["pending"]["action"] == "resume"
    assert sent(sim) == [
        MethodCode.START_COOK_SET,
        MethodCode.RUN_COOK_SPEED_SET,  # slower comes before any change of heat
        MethodCode.RUN_COOK_TEMP_SET,
    ]


def test_hotter_and_slower_in_one_change_slows_down_first(
    sim: C3osSimulator, tmp_path: Path
) -> None:
    with client(sim, tmp_path, panel=True) as c:
        c.post("/api/control/start", json={"duration_s": 90, "temp_c": 60, "speed_level": 12})
        response = c.put("/api/control/run", json={"temp_c": 100, "speed_level": 4})
    assert response.status_code == 200, response.text
    assert sent(sim)[-2:] == [MethodCode.RUN_COOK_SPEED_SET, MethodCode.RUN_COOK_TEMP_SET]


def test_device_limits_are_checked_before_anything_is_queued(
    sim: C3osSimulator, tmp_path: Path
) -> None:
    with client(sim, tmp_path, panel=False) as c:
        too_fast_when_hot = c.post(
            "/api/control/start", json={**JOB, "temp_c": 100, "speed_level": 12}
        )
        nothing = c.post("/api/control/start", json={"duration_s": 60})
        too_hot = c.post("/api/control/start", json={**JOB, "temp_c": 200})
        view = c.get("/api/control").json()

    assert [r.status_code for r in (too_fast_when_hot, nothing, too_hot)] == [422, 422, 422]
    assert view["pending"] is None
    assert sent(sim) == []


def test_keep_warm_and_knead_use_the_programme_profiles(sim: C3osSimulator, tmp_path: Path) -> None:
    with client(sim, tmp_path, panel=True) as c:
        c.post("/api/control/start", json={"mode": "keep_warm", "duration_s": 600, "temp_c": 70})
        keep_warm = sim.commands[-1][1]
        c.post("/api/control/stop")
        c.post("/api/control/start", json={"mode": "knead", "duration_s": 120})
        knead = sim.commands[-1][1]
        only_time = c.put("/api/control/run", json={"speed_level": 2})

    assert keep_warm[7] == 0x01
    assert knead[36:40] == bytes((5, 45, 6, 3))  # speed type 5, raw 45, cycle 6, ratio 3
    assert only_time.status_code == 409


def test_without_a_serial_bridge_there_is_no_control(tmp_path: Path) -> None:
    store = SettingsStore(tmp_path / "config.json", DeviceSettings())
    with TestClient(create_app(settings_store=store, panel_hosts={"testclient"})) as c:
        view = c.get("/api/control").json()
        start = c.post("/api/control/start", json=JOB)

    assert view["available"] is False
    assert start.status_code == 409


def test_messages_show_until_they_expire_or_are_dismissed(
    sim: C3osSimulator, tmp_path: Path
) -> None:
    with client(sim, tmp_path, panel=False) as c:
        shown = c.post("/api/control/message", json={"title": "Küche", "text": "Essen ist fertig"})
        gone = c.delete("/api/control/message")

    assert shown.json()["message"]["text"] == "Essen ist fertig"
    assert gone.json()["message"] is None


def test_the_lid_lock_silence_is_reported_as_locking(sim: C3osSimulator) -> None:
    from opencook.drivers.base import Job
    from opencook.drivers.c3os_serial.cooker import SerialCooker
    from opencook.drivers.c3os_serial.transport import SerialTransport

    cooker = SerialCooker(transport=SerialTransport(port=sim.port, timeout=0.3))
    cooker.start(Job(duration_s=60, speed_level=4))
    assert cooker._read().status_label == "Cooking"
    sim.stop()  # the MCU goes silent
    assert cooker._read().status_label == "Locking"
    cooker._quiet_until = 0.0  # … for longer than a lid lock takes
    assert cooker._read().reachable is False
