#!/usr/bin/env python3
"""Take the README screenshots of the web UI with Playwright.

    python tools/demo.py &                       # simulator + pretend Home Assistant on :8090
    python tools/screenshots.py --remote http://<LAN address of this machine>:8090

Everything shown is demo data: simulated cooker, invented Home Assistant entities and statistics.
`--url` must be an address the demo treats as the cooker's own screen (127.0.0.1); `--remote` is
any other address of the same server, used to send the request that the confirm sheet shows.
"""

from __future__ import annotations

import argparse
import json
import urllib.request
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

from playwright.sync_api import Page, Route, sync_playwright

OUT = Path("docs/screenshots")


def demo_stats() -> dict[str, Any]:
    now = datetime.now(UTC)
    day = now.date()

    def session(days_ago: int, hour: int, name: str, minutes: int, outcome: str) -> dict[str, Any]:
        start = datetime(day.year, day.month, day.day, hour, 0, tzinfo=UTC) - timedelta(days_ago)
        return {
            "name": name,
            "cook_id": None,
            "started_at": start.isoformat(),
            "ended_at": (start + timedelta(minutes=minutes + 5)).isoformat(),
            "cooking_s": minutes * 60,
            "outcome": outcome,
        }

    recent = [
        session(0, 10, "Kartoffelbrei", 24, "completed"),
        session(1, 16, "Gedämpfter Reis", 25, "completed"),
        session(2, 17, "Risotto", 22, "completed"),
        session(3, 6, "Rührei", 6, "completed"),
        session(4, 16, "Kartoffelbrei", 24, "cancelled"),
        session(6, 17, "Gedämpfter Reis", 25, "completed"),
    ]
    counts = [0] * 30
    per_day_ago = {0: 1, 1: 1, 2: 1, 3: 1, 4: 1, 6: 1, 8: 2, 11: 1, 13: 1, 15: 2, 20: 1, 24: 1}
    for d, n in per_day_ago.items():
        counts[29 - d] = n
    hours = [0] * 24
    for h, n in {6: 2, 7: 1, 10: 1, 12: 3, 16: 3, 17: 4, 18: 2}.items():
        hours[h] = n

    def recipe(name: str, count: int, done: int, minutes: int, days_ago: int) -> dict[str, Any]:
        return {
            "name": name,
            "cook_id": None,
            "count": count,
            "completed": done,
            "cooking_s": minutes * 60,
            "last_cooked_at": (now - timedelta(days=days_ago)).isoformat(),
        }

    return {
        "total": 14,
        "completed": 12,
        "cooking_s": 290 * 60,
        "recipes": [
            recipe("Kartoffelbrei", 5, 4, 118, 0),
            recipe("Gedämpfter Reis", 4, 4, 100, 1),
            recipe("Risotto", 3, 3, 64, 2),
            recipe("Rührei", 2, 1, 8, 3),
        ],
        "last_30_days": [
            {"day": (day - timedelta(days=29 - i)).isoformat(), "count": counts[i]}
            for i in range(30)
        ],
        "by_hour": hours,
        "recent": recent,
        "cleaning": {
            "total": 3,
            "completed": 3,
            "last_at": (now - timedelta(days=2)).isoformat(),
            "cooks_since_last": 3,
            "programs": [recipe("Tiefenreinigung", 3, 3, 45, 2)],
            "recent": [],
        },
    }


def fulfill_json(data: dict[str, Any]) -> Any:
    def handler(route: Route) -> None:
        if route.request.method == "GET":
            route.fulfill(content_type="application/json", body=json.dumps(data))
        else:
            route.continue_()

    return handler


def shot(page: Page, name: str, full_page: bool = True) -> None:
    page.wait_for_timeout(1500)
    page.screenshot(path=str(OUT / name), full_page=full_page)
    print("wrote", OUT / name)


def set_value(page: Page, param: str, index: int) -> None:
    page.evaluate(
        "([id, v]) => { const e = document.getElementById(id); e.value = v;"
        " e.dispatchEvent(new Event('input', { bubbles: true })); }",
        [f"p-{param}", index],
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--url", default="http://127.0.0.1:8090")
    parser.add_argument("--remote", help="second address of the server, for the confirm sheet")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)

    def post(base: str, path: str, body: dict[str, Any] | None = None) -> None:
        request = urllib.request.Request(  # noqa: S310 - local demo server
            f"{base}/api/control{path}",
            data=json.dumps(body or {}).encode(),
            headers={"Content-Type": "application/json"},
        )
        urllib.request.urlopen(request).close()  # noqa: S310

    with sync_playwright() as p:
        browser = p.chromium.launch()
        look = {"device_scale_factor": 2, "locale": "de-DE", "timezone_id": "Europe/Berlin"}
        page = browser.new_context(viewport={"width": 800, "height": 1280}, **look).new_page()
        page.route("**/api/stats", fulfill_json(demo_stats()))

        post(args.url, "/stop")
        page.goto(f"{args.url}/")
        shot(page, "panel-home.png", full_page=False)
        if args.remote:
            job = {"duration_s": 720, "temp_c": 100, "speed_level": 2, "name": "Nudelwasser"}
            post(args.remote, "/start", {**job, "source": "Home Assistant"})
            shot(page, "panel-confirm.png", full_page=False)
            page.click("#confirm-no")

        page.click("#open-cook")
        page.wait_for_timeout(800)
        set_value(page, "temp", 8)
        set_value(page, "speed", 4)
        set_value(page, "time", 14)  # last, so the dial shows the remaining time
        page.click("#actions .go")
        page.wait_for_timeout(9000)  # lid lock, then let it warm up a little
        shot(page, "panel-cook.png", full_page=False)
        post(args.url, "/stop")

        page.goto(f"{args.url}/stats")
        shot(page, "stats.png")
        page.goto(f"{args.url}/settings")
        shot(page, "settings.png")

        phone = browser.new_context(viewport={"width": 390, "height": 844}, **look).new_page()
        phone.goto(f"{args.url}/")
        shot(phone, "panel-phone.png", full_page=False)
        browser.close()


if __name__ == "__main__":
    main()
