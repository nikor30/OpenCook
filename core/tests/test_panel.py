"""The panel (start page) in a real browser against the simulator: start a job, confirm sheet."""

from __future__ import annotations

import socket
import threading
import time
from collections.abc import Iterator
from typing import Any

import httpx
import pytest
import uvicorn

from opencook.api.app import create_app
from opencook.drivers.c3os_serial.simulator import C3osSimulator
from opencook.settings import DeviceSettings, SettingsStore

sync_api = pytest.importorskip("playwright.sync_api")

JOB = {"duration_s": 60, "temp_c": 60, "speed_level": 2, "source": "Home Assistant"}


@pytest.fixture(scope="module")
def panel() -> Iterator[tuple[Any, str, set[str]]]:
    """Page, base URL and the set of hosts that count as the cooker's screen (emptied = remote)."""
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    hosts = {"127.0.0.1"}
    with C3osSimulator(live=True) as sim, sync_api.sync_playwright() as p:
        settings = DeviceSettings(serial=f"127.0.0.1:{sim.port}")
        app = create_app(settings_store=SettingsStore(None, settings), panel_hosts=hosts)
        server = uvicorn.Server(uvicorn.Config(app, port=port, log_level="error"))
        threading.Thread(target=server.run, daemon=True).start()
        try:
            browser = p.chromium.launch()
        except Exception as err:
            server.should_exit = True
            pytest.skip(f"kein Chromium für Playwright: {err}")
        page = browser.new_page(viewport={"width": 800, "height": 1280})
        errors: list[str] = []
        page.on("pageerror", lambda e: errors.append(str(e)))
        base = f"http://127.0.0.1:{port}"
        while not server.started:
            time.sleep(0.05)
        page.goto(base)
        yield page, base, hosts
        browser.close()
        server.should_exit = True
        assert not errors


def control(base: str) -> dict[str, Any]:
    data: dict[str, Any] = httpx.get(f"{base}/api/control").json()
    return data


def set_value(page: Any, param: str, index: int) -> None:
    page.evaluate(
        "([id, v]) => { const e = document.getElementById(id); e.value = v;"
        " e.dispatchEvent(new Event('input', { bubbles: true })); }",
        [f"p-{param}", index],
    )


def test_start_and_stop_on_the_panel(panel: tuple[Any, str, set[str]]) -> None:
    page, base, _ = panel
    page.click("#open-cook")
    page.wait_for_timeout(700)
    assert page.is_disabled("#actions .go")  # nothing chosen yet
    set_value(page, "temp", 6)
    set_value(page, "speed", 2)
    page.click("#actions .go")
    page.wait_for_timeout(1500)
    job = control(base)["job"]
    assert job
    assert job["temp_c"]
    assert job["speed_level"] == 2
    page.click("#actions .stop")
    page.wait_for_timeout(1500)
    assert control(base)["job"] is None
    page.click("#close-cook")
    page.wait_for_timeout(700)


def test_remote_request_needs_a_deliberate_yes(panel: tuple[Any, str, set[str]]) -> None:
    page, base, hosts = panel
    hosts.clear()  # this request comes "from elsewhere"
    assert httpx.post(f"{base}/api/control/start", json=JOB).status_code == 202
    hosts.add("127.0.0.1")
    page.wait_for_selector("#confirm-yes", state="visible")
    page.wait_for_timeout(1200)
    assert page.evaluate("window.scrollY + document.querySelector('.stage').scrollTop") == 0
    page.keyboard.press("F5")  # a stray knob press lands on "Ablehnen"
    page.wait_for_timeout(1200)
    state = control(base)
    assert state["job"] is None
    assert state["pending"] is None

    hosts.clear()
    httpx.post(f"{base}/api/control/start", json=JOB)
    hosts.add("127.0.0.1")
    page.wait_for_timeout(1500)
    page.click("#confirm-yes")
    page.wait_for_timeout(1500)
    assert control(base)["job"]["temp_c"] == 60
    httpx.post(f"{base}/api/control/stop")
