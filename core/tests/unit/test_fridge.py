"""The fridge's page, its day counts and the cleaning of its coils."""

from datetime import UTC, date, datetime
from pathlib import Path

import pytest
from test_home import STATES, FakeHA, make

from opencook.db import make_engine
from opencook.ha.fridge import FridgeStore, add_months, fridge

NOW = datetime(2026, 12, 20, 12, 0, tzinfo=UTC)
TODAY = date(2026, 12, 20)


def test_the_page_says_what_is_wrong() -> None:
    def seen(**states: str) -> dict[str, tuple[str, str]]:
        parts = {p: {"state": s, "attributes": {}} for p, s in states.items()}
        parts.setdefault("door", {})["last_changed"] = "2026-12-20T11:55:00+00:00"
        page = fridge(parts, FridgeStore(make_engine(None)), TODAY, NOW)
        assert page is not None
        return {c.name: (c.text, c.level) for c in page.checks}

    good = seen(fridge="5", freezer="-18.0", door="off", wifi="-60")
    assert good["Türen"] == ("Geschlossen", "ok")
    assert good["Gefrieren"] == ("−18 °C", "ok")
    assert good["WLAN"] == ("Gut (-60 dBm)", "ok")
    assert good["Kühlrippen"] == ("Timer nicht gestellt", "hint")
    bad = seen(fridge="7", freezer="-15", door="on", wifi="-85")
    assert bad["Türen"] == ("Seit 5 min offen", "bad")
    assert bad["Kühlen"] == ("7 °C, empfohlen 2 bis 5 °C", "hint")
    assert (bad["Gefrieren"][1], bad["WLAN"][1]) == ("hint", "hint")
    assert fridge({"fridge": {"state": "unavailable"}}, None, TODAY, NOW) is None


def test_counters_add_up_per_day_and_survive_a_restart() -> None:
    store = FridgeStore(make_engine(None))

    def read(day: int, energy: int | None, openings: int) -> None:
        store.count(date(2026, 12, day), {"energy": energy, "openings": openings})

    read(17, 500, 40)  # only says where to start
    read(17, 520, 41)
    read(18, 1520, 61)
    read(19, None, 61)  # offline
    read(19, 100, 5)  # reconnected: counts from 0 again
    read(19, 1300, 5)
    read(20, 1400, 9)
    stats = store.stats(TODAY)
    assert (stats.today_wh, stats.today_openings) == (100, 4)
    assert (stats.days, stats.day_wh, stats.day_openings) == (2, 1150, 12)


def test_the_coils_are_due_after_the_chosen_months() -> None:
    store = FridgeStore(make_engine(None))
    assert (store.coils(TODAY).months, store.coils(TODAY).due_in) == (6, None)
    store.clean(TODAY, None)
    assert (store.coils(TODAY).due, store.coils(TODAY).due_in) == (date(2027, 6, 20), 182)
    store.clean(date(2027, 1, 5), 3)  # a new interval counts from the cleaning, not from today
    assert store.coils(date(2027, 3, 21)).due_in == -1
    fresh = FridgeStore(make_engine(None))
    fresh.clean(TODAY, 12)  # nobody knows when it was cleaned: the timer starts now
    coils = fresh.coils(TODAY)
    assert (coils.cleaned, coils.due_in, coils.total) == (None, 365, 365)
    assert add_months(date(2026, 8, 31), 6) == date(2027, 2, 28)
    assert add_months(date(2026, 12, 31), 12) == date(2027, 12, 31)


def test_the_fridge_takes_commands(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setitem(
        STATES, "number.kalt_solltemperatur", {"state": "5", "attributes": {"min": 1, "max": 7}}
    )
    monkeypatch.setitem(STATES, "switch.kalt_express_mode", {"state": "on"})
    monkeypatch.setitem(STATES, "binary_sensor.kalt_display_lock", {"state": "on"})
    ha = FakeHA()
    with make(tmp_path, ha, ha_fridge="kalt", ha_entities=["light.kueche"]) as c:
        codes = [
            c.post("/api/home/fridge", json=body).status_code
            for body in (
                {"action": "fridge", "value": "4"},
                {"action": "freezer", "value": "-20"},
                {"action": "freezer", "value": "20"},
                {"action": "fridge", "value": "kalt"},
                {"action": "switch", "value": "express_freeze"},
                {"action": "switch", "value": "lock"},
                {"action": "air", "value": "Power"},
                {"action": "diagnose"},
                {"action": "months", "value": "3"},
                {"action": "months", "value": "0"},
                {"action": "cleaned"},
            )
        ]
        page = c.get("/api/home").json()["fridge"]
    with make(tmp_path, FakeHA()) as c:
        unset = c.post("/api/home/fridge", json={"action": "diagnose"}).status_code

    assert (codes, unset) == ([204, 204, 422, 422, 204, 422, 204, 204, 204, 422, 204], 409)
    assert (page["fridge"], page["switches"], page["coils"]["months"]) == (
        5,
        {"express_freeze": True},
        3,
    )
    assert page["locked"]
    assert page["coils"]["cleaned"]
    assert [(path.rsplit("/", 1)[1], body) for _, path, body in ha.calls] == [
        ("set_value", {"entity_id": "number.kalt_solltemperatur", "value": 4}),
        ("set_value", {"entity_id": "number.kalt_gefrierfach_solltemperatur", "value": -20}),
        ("toggle", {"entity_id": "switch.kalt_express_mode"}),
        ("select_option", {"entity_id": "select.kalt_fresh_air_filter", "option": "Power"}),
        ("press", {"entity_id": "button.kalt_diagnose"}),
    ]
