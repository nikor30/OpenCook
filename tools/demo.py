"""Run OpenCook against the simulator and a pretend Home Assistant, to look at and try the UI.

Nothing here touches the real cooker or a real Home Assistant. Start with:

    python tools/demo.py [--port 8090] [--panel HOST ...]

`--panel` names clients that count as the cooker's own screen (they may start heat and blade
without a second confirmation). Without it only this machine (127.0.0.1) does.
"""

from __future__ import annotations

import argparse
import json
import struct
import time
import zlib
from datetime import UTC, datetime, timedelta
from typing import Literal

import httpx
import uvicorn

from opencook.api.app import create_app
from opencook.db import make_engine
from opencook.drivers.c3os_serial.simulator import C3osSimulator
from opencook.history import HistoryStore
from opencook.recipes.store import RecipeStore
from opencook.settings import DeviceSettings, SettingsStore

DEMO_KEY = "demo-" + "0" * 40  # obviously fake access token


MOTION = "binary_sensor.kueche_bewegung"  # wakes the screen; switch it with POST /demo/presence/off


def entities() -> dict[str, dict[str, object]]:
    tomorrow = (datetime.now() + timedelta(days=1)).strftime("%Y-%m-%d 00:00:00")
    return {
        "weather.zuhause": {"state": "partlycloudy", "attributes": {"temperature": 7.4}},
        "light.kueche": {
            "state": "on",
            "attributes": {"friendly_name": "Küche", "brightness": 204},
        },
        "light.esstisch": {"state": "off", "attributes": {"friendly_name": "Esstisch"}},
        "switch.dunstabzug": {"state": "off", "attributes": {"friendly_name": "Dunstabzug"}},
        "sensor.aussen": {
            "state": "4.3",
            "attributes": {
                "friendly_name": "Draußen",
                "unit_of_measurement": "°C",
                "device_class": "temperature",
            },
        },
        "climate.wohnen": {
            "state": "heat",
            "attributes": {
                "friendly_name": "Wohnzimmer",
                "current_temperature": 20.5,
                "temperature": 21,
                "hvac_action": "heating",
            },
        },
        "binary_sensor.haustuer": {
            "state": "off",
            "attributes": {"friendly_name": "Haustür", "device_class": "door"},
        },
        "media_player.kueche": {
            "state": "playing",
            "attributes": {
                "friendly_name": "Küchenradio",
                "media_title": "Morning Show",
                "media_artist": "Radio Eins",
                "volume_level": 0.35,
            },
        },
        "calendar.abfall": {
            "state": "off",
            "attributes": {
                "friendly_name": "Abfall",
                "message": "Restmüll",
                "start_time": tomorrow,
                "all_day": True,
            },
        },
        "timer.eier": {
            "state": "active",
            "attributes": {
                "friendly_name": "Eier",
                "finishes_at": (datetime.now(UTC) + timedelta(minutes=6)).isoformat(),
            },
        },
        "scene.abendessen": {
            "state": "2026-01-01T18:00:00",
            "attributes": {"friendly_name": "Abendessen"},
        },
        "person.alex": {"state": "home", "attributes": {"friendly_name": "Alex"}},
        "camera.haustuer": {"state": "idle", "attributes": {"friendly_name": "Haustür"}},
        "event.klingel": {"state": "unknown", "attributes": {"device_class": "doorbell"}},
        MOTION: {"state": "on", "attributes": {"device_class": "motion"}},
    }


def picture(width: int = 320, height: int = 180) -> bytes:
    """A PNG that changes every second, so the door view can be seen refreshing."""
    bar = int(time.time()) % width
    row = b"\x00" + b"".join(
        bytes((255, 200, 120) if abs(x - bar) < 6 else (40 + x // 4, 60, 90)) for x in range(width)
    )

    def chunk(kind: bytes, data: bytes) -> bytes:
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))

    head = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", head)
        + chunk(b"IDAT", zlib.compress(row * height))
        + chunk(b"IEND", b"")
    )


def fake_home_assistant(states: dict[str, dict[str, object]]) -> httpx.MockTransport:
    def handle(request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if request.method == "POST":
            body = json.loads(request.content)
            state = states[body["entity_id"]]
            attributes: dict[str, object] = state["attributes"]  # type: ignore[assignment]
            if path.endswith("/volume_set"):
                attributes["volume_level"] = body["volume_level"]
            elif path.endswith("_track"):
                attributes["media_title"] = "Nächstes Lied" if "next" in path else "Voriges Lied"
            else:
                flip = {"on": "off", "off": "on", "playing": "paused", "paused": "playing"}
                state["state"] = flip.get(str(state["state"]), state["state"])
            return httpx.Response(200, json=[])
        if path.startswith("/api/camera_proxy/"):
            return httpx.Response(200, content=picture(), headers={"content-type": "image/png"})
        if path == "/api/states":
            return httpx.Response(200, json=[{"entity_id": k, **v} for k, v in states.items()])
        entity_id = path.removeprefix("/api/states/")
        if entity_id in states:
            return httpx.Response(200, json={"entity_id": entity_id, **states[entity_id]})
        return httpx.Response(200 if path == "/api/" else 404, json={})

    return httpx.MockTransport(handle)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--port", type=int, default=8090)
    parser.add_argument("--panel", action="append", default=["127.0.0.1"], metavar="HOST")
    args = parser.parse_args()

    with C3osSimulator(live=True) as simulator:
        simulator.set_weight(253)
        states = entities()
        settings = DeviceSettings(
            serial=f"127.0.0.1:{simulator.port}",
            ha_url="http://home-assistant.demo",
            ha_token=DEMO_KEY,
            ha_entities=[e for e in states if e != MOTION],
            ha_wake=[MOTION],
        )
        engine = make_engine(None)
        app = create_app(
            store=HistoryStore(engine),
            recipes=RecipeStore(engine),
            settings_store=SettingsStore(None, settings),
            ha_transport=fake_home_assistant(states),
            panel_hosts=set(args.panel),
        )

        @app.post("/demo/ring", status_code=204)
        def ring() -> None:
            """Someone rings at the pretend door."""
            states["event.klingel"]["state"] = datetime.now(UTC).isoformat()

        @app.post("/demo/presence/{state}", status_code=204)
        def presence(state: Literal["on", "off"]) -> None:
            """Someone walks into the pretend kitchen, or leaves it."""
            states[MOTION]["state"] = state

        print(f"OpenCook demo (simulator, pretend Home Assistant): http://127.0.0.1:{args.port}/")
        uvicorn.run(app, host="0.0.0.0", port=args.port, log_level="warning")  # noqa: S104 - the cooker's screen must reach it


if __name__ == "__main__":
    main()
