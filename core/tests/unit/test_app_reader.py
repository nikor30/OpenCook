"""The OpenCook app on the cooker as the server's source of state."""

import importlib.util
from pathlib import Path

import httpx
import pytest

from opencook.api.app import default_reader
from opencook.drivers.app import AppReader
from opencook.settings import DeviceSettings, SettingsUpdate

ROOT = Path(__file__).parents[3]
# What the app answers (android/…/Api.kt, `stateJson`).
STATE = {
    "reachable": True,
    "updated_at": "2026-12-15T18:35:20.637Z",
    "status": 1,
    "status_label": "Cooking",
    "remaining_s": 286,
    "fault": None,
    "cook_type": 0,
    "cook_name": "Manuell",
    "raw": {"weight_g": 253, "temp_c": 40, "job": {"mode": "manual", "duration_s": 300}},
}


async def test_reads_the_state_the_app_serves() -> None:
    served = httpx.MockTransport(lambda _: httpx.Response(200, json=STATE))
    reader = AppReader("http://cooker:8080", served)
    state = await reader.read_state()
    assert (state.reachable, state.status_label, state.remaining_s) == (True, "Cooking", 286)
    assert state.raw["weight_g"] == 253


@pytest.mark.parametrize("reply", [httpx.Response(500), httpx.Response(200, text="<html>")])
async def test_an_app_that_does_not_answer_properly_is_unreachable(reply: httpx.Response) -> None:
    reader = AppReader("http://cooker:8080", httpx.MockTransport(lambda _: reply))
    assert (await reader.read_state()).reachable is False


def test_the_serial_setting_takes_the_app_address() -> None:
    assert SettingsUpdate(serial="http://192.0.2.10:8080").serial == "http://192.0.2.10:8080"
    settings = DeviceSettings(serial="http://192.0.2.10:8080")
    assert settings.serial_address is None
    assert isinstance(default_reader(settings), AppReader)
    assert DeviceSettings(serial="127.0.0.1:5200").app_url is None


def test_the_android_test_vectors_are_up_to_date() -> None:
    """The Kotlin driver is tested against bytes from the Python driver; keep them in step."""
    path = ROOT / "tools/android_vectors.py"
    spec = importlib.util.spec_from_file_location("android_vectors", path)
    assert spec is not None
    assert spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    assert module.OUT.read_text() == module.render(), "run: python tools/android_vectors.py"
