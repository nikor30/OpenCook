"""Home Assistant on the standby screen, against a fake Home Assistant."""

import json
from datetime import UTC, date, datetime, timedelta
from pathlib import Path

import httpx
import pytest
from fastapi.testclient import TestClient

from opencook.api.app import create_app
from opencook.db import make_engine
from opencook.ha.client import (
    Dishwasher,
    Door,
    alerts,
    dishwasher,
    door,
    present,
    tile,
)
from opencook.ha.washes import WashStats, WashStore
from opencook.settings import DeviceSettings, SettingsStore

FAKE_HA_KEY = "x" * 40  # obviously fake access token
STATES = {
    "light.kueche": {"state": "on", "attributes": {"friendly_name": "Küche", "brightness": 128}},
    "sensor.aussen": {
        "state": "4.26",
        "attributes": {
            "friendly_name": "Außen",
            "unit_of_measurement": "°C",
            "device_class": "temperature",
        },
    },
    "weather.zuhause": {"state": "partlycloudy", "attributes": {"temperature": 7.4}},
    "lock.haustuer": {"state": "locked", "attributes": {"friendly_name": "Haustür"}},
    "media_player.kueche": {
        "state": "playing",
        "attributes": {"friendly_name": "Radio", "media_title": "Song", "volume_level": 0.4},
    },
    "camera.haustuer": {"state": "idle", "attributes": {"friendly_name": "Haustür"}},
    "event.klingel": {
        "state": "2026-01-23T17:48:39.256+00:00",
        "attributes": {"device_class": "doorbell"},
    },
}


class FakeHA:
    def __init__(self) -> None:
        self.calls: list[tuple[str, str, dict[str, str]]] = []

    def __call__(self, request: httpx.Request) -> httpx.Response:
        if request.headers.get("authorization") != f"Bearer {FAKE_HA_KEY}":
            return httpx.Response(401)
        path = request.url.path
        if request.method == "POST":
            self.calls.append((request.method, path, json.loads(request.content)))
            return httpx.Response(200, json=[])
        if path == "/api/camera_proxy/camera.haustuer":
            return httpx.Response(
                200, content=b"jpeg-bytes", headers={"content-type": "image/jpeg"}
            )
        if path == "/api/states":
            return httpx.Response(200, json=[{"entity_id": k, **v} for k, v in STATES.items()])
        entity_id = path.removeprefix("/api/states/")
        if entity_id in STATES:
            return httpx.Response(200, json={"entity_id": entity_id, **STATES[entity_id]})
        return httpx.Response(404)


def make(tmp_path: Path, ha: FakeHA, panel: bool = True, **settings: object) -> TestClient:
    defaults = {"ha_url": "http://ha.test:8123", "ha_token": FAKE_HA_KEY, **settings}
    store = SettingsStore(tmp_path / "config.json", DeviceSettings(**defaults))  # type: ignore[arg-type]
    hosts = {"testclient"} if panel else set()
    return TestClient(
        create_app(settings_store=store, ha_transport=httpx.MockTransport(ha), panel_hosts=hosts)
    )


def test_chosen_entities_become_tiles_and_weather(tmp_path: Path) -> None:
    entities = ["light.kueche", "sensor.aussen", "weather.zuhause", "sensor.gone"]
    with make(tmp_path, FakeHA(), ha_entities=entities) as c:
        home = c.get("/api/home").json()

    assert home["reachable"] is True
    assert (home["weather"]["value"], home["weather"]["detail"]) == ("7°", "Heiter")
    tiles = {t["entity_id"]: t for t in home["tiles"]}
    assert tiles["light.kueche"] == {**tiles["light.kueche"], "active": True, "detail": "50 %"}
    assert tiles["sensor.aussen"]["value"] == "4,3 °C"
    assert tiles["sensor.gone"]["available"] is False


def test_a_press_calls_the_fixed_service_of_the_domain(tmp_path: Path) -> None:
    ha = FakeHA()
    with make(tmp_path, ha, ha_entities=["light.kueche", "lock.haustuer"]) as c:
        codes = [
            c.post("/api/home/press", json={"entity_id": entity}).status_code
            for entity in ("light.kueche", "lock.haustuer", "light.not_chosen")
        ]

    # Chosen light toggles; the lock is display-only; anything not chosen does not exist.
    assert codes == [204, 409, 404]
    assert ha.calls == [
        ("POST", "/api/services/homeassistant/toggle", {"entity_id": "light.kueche"})
    ]


def test_the_ha_token_never_leaves_the_server(tmp_path: Path) -> None:
    with make(tmp_path, FakeHA()) as c:
        saved = c.put("/api/settings", json={"ha_entities": ["Light.Kueche ", "light.kueche"]})
        settings = c.get("/api/settings").json()
        options = c.get("/api/home/entities").json()

    assert FAKE_HA_KEY not in saved.text + str(settings)
    assert settings["ha_token_set"] is True
    assert settings["ha_entities"] == ["light.kueche"]
    assert {"entity_id": "lock.haustuer", "name": "Haustür"} in options


def test_bad_token_and_missing_setup_are_reported(tmp_path: Path) -> None:
    with make(tmp_path, FakeHA(), ha_token="y" * 40, ha_entities=["light.kueche"]) as c:
        denied = c.get("/api/home").json()
    with make(tmp_path, FakeHA(), ha_url="") as c:
        unset = c.get("/api/home").json()

    assert (denied["reachable"], denied["error"]) == (False, "Token abgelehnt")
    assert unset == {**unset, "configured": False, "tiles": []}


def test_tiles_speak_german() -> None:
    today = date(2026, 12, 15)

    def show(entity_id: str, state: str, **attributes: object) -> tuple[str, str | None]:
        t = tile({"entity_id": entity_id, "state": state, "attributes": attributes}, today)
        return t.value, t.detail

    assert show("binary_sensor.tuer", "on", device_class="door") == ("Offen", None)
    assert show("climate.wohnen", "heat", current_temperature=20.5, temperature=21) == (
        "20,5°",
        "Ziel 21°",
    )
    assert show(
        "calendar.muell", "off", message="Restmüll", start_time="2026-12-16 00:00:00", all_day=True
    ) == ("Restmüll", "Morgen")
    assert show("media_player.kueche", "playing", media_title="Song", media_artist="Band") == (
        "Läuft",
        "Song – Band",
    )
    assert show("sensor.spueler_operation_state", "run", device_class="enum") == ("Läuft", None)
    assert show(
        "sensor.spueler_restzeit", "4.1666", device_class="duration", unit_of_measurement="h"
    ) == ("4:10 h", None)
    assert show("sensor.spueler_programm", "dishcare_dishwasher_program_eco50")[0] == "Eco 50°"
    assert show("sensor.spueler_door", "open", device_class="enum") == ("Offen", None)


def test_the_dishwasher_is_one_page_and_takes_commands(tmp_path: Path) -> None:
    programs = ["dishcare_dishwasher_program_eco50", "dishcare_dishwasher_program_quick45"]

    def machine(**states: str) -> Dishwasher | None:
        parts = {part: {"state": state, "attributes": {}} for part, state in states.items()}
        parts["remaining"] = {"state": "4.1666", "attributes": {"unit_of_measurement": "h"}}
        parts["selected"] = {
            "state": states.get("selected", "unavailable"),
            "attributes": {"options": programs},
        }
        return dishwasher(parts)

    assert machine(state="unavailable") is None
    run = machine(state="run", active=programs[0], phase="prerinse", progress="4.0", abort="x")
    assert run is not None
    assert (run.text, run.program, run.phase, run.remaining_min, run.progress) == (
        "Läuft",
        "Eco 50°",
        "Vorspülen",
        250,
        0.04,
    )
    assert (run.can_start, run.can_abort, run.programs) == (False, True, [])
    ready = machine(
        state="ready",
        selected=programs[1],
        start="unknown",
        rinse_aid="empty",
        salt="full",
        energy="69.0",
        care="22",
        smart_filter_cleaning="on",
        machine_care="off",
    )
    assert ready is not None
    assert (ready.program, ready.can_start, ready.remaining_min) == ("Schnell 45°", True, None)
    assert [p.name for p in ready.programs] == ["Eco 50°", "Schnell 45°"]
    assert [(s.name, s.text, s.ok) for s in ready.supplies] == [
        ("Salz", "Genug", True),
        ("Klarspüler", "Leer", False),
    ]
    assert (ready.notes, ready.energy, ready.water, ready.care_in) == (
        ["Filter reinigen"],
        69,
        None,
        22,
    )

    ha = FakeHA()
    with make(tmp_path, ha, ha_dishwasher="spueler") as c:
        shown = c.get("/api/home").json()["dishwasher"]
        codes = [
            c.post("/api/home/dishwasher", json=body).status_code
            for body in (
                {"action": "program", "value": programs[1]},
                {"action": "option", "value": "half_load"},
                {"action": "start"},
                {"action": "option", "value": "self_destruct"},
                {"action": "delay", "value": "7200"},
                {"action": "delay", "value": "soon"},
                {"action": "tabs", "value": "0"},
                {"action": "tabs", "value": "60"},  # the fake home has no start counter
            )
        ]
    with make(tmp_path, FakeHA()) as c:
        unset = c.post("/api/home/dishwasher", json={"action": "start"}).status_code

    assert shown is None  # the fake home has no such machine
    assert (codes, unset) == ([204, 204, 204, 422, 204, 422, 422, 502], 409)
    assert [(path, body) for _, path, body in ha.calls] == [
        (
            "/api/services/select/select_option",
            {"entity_id": "select.spueler_selected_program", "option": programs[1]},
        ),
        ("/api/services/homeassistant/toggle", {"entity_id": "switch.spueler_half_load"}),
        ("/api/services/button/press", {"entity_id": "button.spueler_start"}),
        ("/api/services/number/set_value", {"entity_id": "number.spueler_start_in", "value": 7200}),
    ]


def test_a_finished_run_is_kept_and_a_new_pack_counts_down(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    eco = "dishcare_dishwasher_program_eco50"
    run = {"Last Start": "2026-12-19T19:01:21+00:00", "Last End": "2026-12-19T23:37:14+00:00"}
    machine = {
        "sensor.wasch_operation_state": {"state": "ready"},
        "sensor.wasch_start_count": {"state": "1093", "attributes": run},
        "sensor.wasch_energy_forecast": {"state": "69.0"},
        "select.wasch_selected_program": {"state": eco, "attributes": {"options": [eco]}},
        "number.wasch_start_in": {"state": "0"},
    }
    for entity, state in machine.items():
        monkeypatch.setitem(STATES, entity, state)
    with make(tmp_path, FakeHA(), ha_dishwasher="wasch", ha_entities=["light.kueche"]) as c:
        before = c.get("/api/home").json()["dishwasher"]
        assert (
            c.post("/api/home/dishwasher", json={"action": "tabs", "value": "60"}).status_code
            == 204
        )
        STATES["sensor.wasch_start_count"] = {"state": "1095", "attributes": run}
        after = c.get("/api/home").json()["dishwasher"]["stats"]

    assert (before["start_in_s"], before["stats"]["starts"], before["stats"]["runs"]) == (
        0,
        1093,
        1,
    )
    assert (before["stats"]["favourite"], before["stats"]["energy"]) == ("Eco 50°", 69)
    assert (before["stats"]["last_min"], before["stats"]["tabs_left"]) == (276, None)
    assert (after["runs"], after["tabs_left"], after["tabs_pack"]) == (1, 58, 60)


def test_runs_are_kept_and_tabs_count_down_with_the_machine() -> None:
    store = WashStore(make_engine(None))
    eco, quick = "dishcare_dishwasher_program_eco50", "dishcare_dishwasher_program_quick45"
    now = datetime(2026, 12, 20, 12, 0, tzinfo=UTC)
    assert store.stats(now, 1093) == WashStats(starts=1093)

    def ran(days_ago: int, minutes: int, program: str, energy: int | None) -> None:
        start = now - timedelta(days=days_ago)
        store.record(start, start + timedelta(minutes=minutes), program, energy, None)

    ran(40, 240, eco, 60)
    ran(2, 270, eco, 70)
    ran(1, 45, quick, 95)
    ran(1, 45, quick, 95)  # the machine reports its last run again and again
    store.refill(60, 1090)
    stats = store.stats(now, 1093)
    assert (stats.runs, stats.month_runs, stats.month_min) == (3, 2, 315)
    assert (stats.favourite, stats.favourite_runs, stats.energy, stats.water) == (eco, 2, 75, None)
    assert (stats.last_start, stats.last_min) == (now - timedelta(days=1), 45)
    assert (stats.tabs_left, stats.tabs_pack) == (57, 60)
    assert store.stats(now, 1200).tabs_left == 0
    assert store.stats(now, None).tabs_left is None  # the counter is not there: no guess


def test_a_finish_time_counts_down() -> None:
    done = tile(
        {
            "entity_id": "sensor.spueler_program_finish_time",
            "state": "2026-12-19T19:42:00+00:00",
            "attributes": {"device_class": "timestamp"},
        },
        date(2026, 12, 19),
    )
    assert done.until == datetime(2026, 12, 19, 19, 42, tzinfo=UTC)


def test_the_door_is_the_chosen_camera_and_rings_for_a_while() -> None:
    now = datetime(2026, 12, 15, 18, 0, tzinfo=UTC)
    camera = {"entity_id": "camera.haustuer", "attributes": {"friendly_name": "Haustür Snapshot"}}
    assert door([camera], now) == Door(entity_id="camera.haustuer", name="Haustür")

    def ringing(state: str) -> bool:
        bell = {
            "entity_id": "event.klingel",
            "state": state,
            "attributes": STATES["event.klingel"]["attributes"],
        }
        found = door([camera, bell], now)
        assert found is not None
        return found.ringing

    assert door([{"entity_id": "event.klingel", "state": "2026-12-15T17:59:30+00:00"}], now) is None
    assert ringing("2026-12-15T17:59:30+00:00") is True
    assert ringing("2026-12-15T17:00:00+00:00") is False
    assert ringing("unknown") is False  # never rung yet


def test_someone_is_there_while_a_sensor_is_on_or_just_went_off(tmp_path: Path) -> None:
    now = datetime(2026, 12, 15, 18, 0, tzinfo=UTC)

    def sensor(state: str, changed: str = "2026-12-15T17:00:00+00:00") -> dict[str, str]:
        return {"entity_id": "binary_sensor.bewegung", "state": state, "last_changed": changed}

    assert present([sensor("off"), sensor("on")], now) is True
    assert present([sensor("off", "2026-12-15T17:59:45+00:00")], now) is True  # 15 s ago
    assert present([sensor("off")], now) is False
    # No sensor chosen, or none answers: nobody can tell, so the screen stays awake.
    assert present([], now) is None
    assert present([sensor("unavailable"), sensor("off", "gestern")], now) is False
    assert present([sensor("unavailable")], now) is None

    with make(tmp_path, FakeHA(), ha_entities=["light.kueche"], ha_wake=["light.kueche"]) as c:
        awake = c.get("/api/home").json()["present"]
        twice = {"ha_wake": ["binary_sensor.flur", "binary_sensor.flur"]}
        saved = c.put("/api/settings", json=twice).json()["settings"]
    assert awake is True  # anything that is "on" counts
    assert saved["ha_wake"] == ["binary_sensor.flur"]


def test_music_and_the_door_picture_go_through_the_core(tmp_path: Path) -> None:
    ha = FakeHA()
    chosen = ["media_player.kueche", "camera.haustuer", "event.klingel", "light.kueche"]
    radio = "media_player.kueche"
    with make(tmp_path, ha, ha_entities=chosen) as c:
        home = c.get("/api/home").json()
        picture = c.get("/api/home/door/image")
        codes = [
            c.post("/api/home/media", json=body).status_code
            for body in (
                {"entity_id": radio, "action": "next"},
                {"entity_id": radio, "action": "volume", "volume": 0.3},
                {"entity_id": radio, "action": "volume"},
                {"entity_id": radio, "action": "volume", "volume": 3},
                {"entity_id": "light.kueche", "action": "next"},
                {"entity_id": "media_player.other", "action": "next"},
            )
        ]
    with make(tmp_path, ha, ha_entities=["light.kueche"]) as c:
        no_camera = c.get("/api/home/door/image").status_code
    with make(tmp_path, ha, panel=False, ha_entities=chosen) as c:
        elsewhere = c.get("/api/home/door/image").status_code

    # Camera and doorbell are the door, not tiles.
    assert [t["entity_id"] for t in home["tiles"]] == [radio, "light.kueche"]
    assert home["tiles"][0]["volume"] == 0.4
    assert (home["door"]["entity_id"], home["door"]["ringing"]) == ("camera.haustuer", False)
    assert (picture.content, picture.headers["content-type"]) == (b"jpeg-bytes", "image/jpeg")
    assert codes == [204, 204, 422, 422, 404, 404]
    assert (no_camera, elsewhere) == (404, 403)  # the picture is for the cooker's screen only
    assert ha.calls == [
        ("POST", "/api/services/media_player/media_next_track", {"entity_id": radio}),
        (
            "POST",
            "/api/services/media_player/volume_set",
            {"entity_id": radio, "volume_level": 0.3},
        ),
    ]


def test_a_door_left_open_warns_after_a_minute() -> None:
    now = datetime(2026, 12, 15, 18, 0, tzinfo=UTC)

    def sensor(state: str, changed: str, name: str, kind: str = "door") -> dict[str, object]:
        attributes = {"friendly_name": name, "device_class": kind}
        return {
            "entity_id": "binary_sensor.x",
            "state": state,
            "last_changed": changed,
            "attributes": attributes,
        }

    a_while = "2026-12-15T17:58:00+00:00"
    assert alerts([sensor("on", "2026-12-15T17:59:30+00:00", "Kühlschrank Door open")], now) == []
    assert alerts([sensor("off", a_while, "Kühlschrank Door open")], now) == []
    assert alerts(
        [
            sensor("on", a_while, "Kühlschrank Door open"),
            sensor("on", a_while, "Keller Tür"),
            sensor("on", a_while, "Waschmaschine", "moisture"),
            sensor("on", a_while, "Etwas", "vibration"),
        ],
        now,
    ) == [
        "Kühlschrank: Tür offen",
        "Keller: Tür offen",
        "Waschmaschine: Wasser erkannt",
        "Etwas: meldet sich",
    ]


def test_warnings_and_the_shopping_list_are_chosen_in_the_settings(tmp_path: Path) -> None:
    ha = FakeHA()
    with make(tmp_path, ha, ha_entities=["light.kueche"]) as c:
        bad = [
            c.put("/api/settings", json=body).status_code
            for body in ({"ha_alerts": ["light.kueche"]}, {"ha_shopping": "light.kueche"})
        ]
        unset = c.post("/api/home/shopping", json={"items": ["Mehl"]}).status_code
        saved = c.put(
            "/api/settings",
            json={"ha_alerts": ["binary_sensor.tuer"], "ha_shopping": "todo.Einkauf "},
        ).json()["settings"]
        home = c.get("/api/home").json()
        bodies: list[dict[str, list[str]]] = [
            {"items": [" ", ""]},
            {"items": []},
            {"items": [" 500 g Mehl ", "", "Eier"]},
        ]
        codes = [c.post("/api/home/shopping", json=body).status_code for body in bodies]

    assert bad == [422, 422]
    assert unset == 409
    assert (saved["ha_alerts"], saved["ha_shopping"]) == (["binary_sensor.tuer"], "todo.einkauf")
    assert (home["shopping"], home["alerts"]) == (True, [])
    assert codes == [422, 422, 204]
    assert ha.calls == [
        (
            "POST",
            "/api/services/todo/add_item",
            {"entity_id": "todo.einkauf", "item": "500 g Mehl"},
        ),
        ("POST", "/api/services/todo/add_item", {"entity_id": "todo.einkauf", "item": "Eier"}),
    ]


def test_a_todo_list_shows_how_much_is_open() -> None:
    t = tile({"entity_id": "todo.einkauf", "state": "3", "attributes": {}}, date(2026, 12, 15))
    assert (t.value, t.icon) == ("3 offen", "list")


def test_a_light_sensor_reports_lux(tmp_path: Path) -> None:
    STATES["sensor.garten_lux"] = {"state": "412.5", "attributes": {}, "last_changed": "x"}
    try:
        with make(
            tmp_path, FakeHA(), ha_entities=["light.kueche"], ha_lux="sensor.garten_lux"
        ) as c:
            lux = c.get("/api/home").json()["lux"]
            bad = c.put("/api/settings", json={"ha_lux": "light.kueche"}).status_code
    finally:
        del STATES["sensor.garten_lux"]
    assert lux == 412.5
    assert bad == 422


def test_a_message_goes_to_the_cooks_phone(tmp_path: Path) -> None:
    ha = FakeHA()
    phones = {"niki": "notify.mobile_app_nikisiphone", "niko": "notify.mobile_app_iphone"}
    with make(tmp_path, ha, ha_entities=["light.kueche"], ha_notify=phones) as c:
        sent = c.post("/api/home/notify", json={"user": "niki", "message": "Fertig!"}).status_code
        fallback = c.post("/api/home/notify", json={"user": "gast", "message": "x"}).status_code
    assert (sent, fallback) == (204, 204)
    assert ha.calls[0][1] == "/api/services/notify/mobile_app_nikisiphone"
    assert ha.calls[0][2] == {"title": "Bimbi", "message": "Fertig!"}
    assert ha.calls[1][1] == "/api/services/notify/mobile_app_nikisiphone"  # first phone set up
    with make(tmp_path, FakeHA(), ha_entities=["light.kueche"]) as c:
        assert c.post("/api/home/notify", json={"message": "x"}).status_code == 409
