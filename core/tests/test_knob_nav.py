"""Drehknopf-Steuerung in nav.js (F3 = rechts, F4 = links, F5 = drücken) im echten Browser."""

from __future__ import annotations

from pathlib import Path

import pytest

sync_api = pytest.importorskip("playwright.sync_api")

NAV_JS = (Path(__file__).parents[1] / "opencook/api/static/nav.js").read_text()
PAGE = """<nav id="tabs"></nav>
<input id="temp" type="number" value="90" step="5" min="35" max="150">
<button id="go" onclick="window.clicked = true">Start</button>"""


@pytest.fixture(scope="module")
def page():  # type: ignore[no-untyped-def]
    with sync_api.sync_playwright() as p:
        try:
            browser = p.chromium.launch()
        except Exception as err:  # noqa: BLE001 - Browser nicht installiert
            pytest.skip(f"kein Chromium für Playwright: {err}")
        pg = browser.new_page()
        yield pg
        browser.close()


def load(page) -> None:  # type: ignore[no-untyped-def]
    page.set_content(PAGE)
    page.add_script_tag(content=NAV_JS)


def focused(page) -> str:  # type: ignore[no-untyped-def]
    return page.evaluate("document.activeElement.id || document.activeElement.textContent.trim()")


def test_turning_moves_focus_and_wraps(page) -> None:  # type: ignore[no-untyped-def]
    load(page)
    page.keyboard.press("F3")
    assert focused(page) == "Live"  # erstes Element: erster Tab
    page.keyboard.press("F4")
    assert focused(page) == "go"  # links vom ersten -> letztes


def test_press_clicks_button(page) -> None:  # type: ignore[no-untyped-def]
    load(page)
    page.focus("#go")
    page.keyboard.press("F5")
    assert page.evaluate("window.clicked") is True


def test_press_on_number_enters_adjust_mode(page) -> None:  # type: ignore[no-untyped-def]
    load(page)
    page.focus("#temp")
    page.keyboard.press("F5")  # Einstellmodus an
    page.keyboard.press("F3")
    page.keyboard.press("F3")
    page.keyboard.press("F4")
    assert page.input_value("#temp") == "95"  # 90 +5 +5 -5
    assert focused(page) == "temp"  # Fokus bleibt im Einstellmodus
    page.keyboard.press("F5")  # Einstellmodus aus
    page.keyboard.press("F3")
    assert focused(page) == "go"  # jetzt bewegt Drehen wieder den Fokus


def test_adjust_respects_input_limits(page) -> None:  # type: ignore[no-untyped-def]
    load(page)
    page.fill("#temp", "150")
    page.focus("#temp")
    page.keyboard.press("F5")
    page.keyboard.press("F3")
    assert page.input_value("#temp") == "150"  # max des Felds wird nicht überschritten


def test_keyup_alone_is_enough(page) -> None:  # type: ignore[no-untyped-def]
    # Die Geräte-WebView (Chrome 74) liefert für F3 nur keyup, kein keydown.
    load(page)
    page.keyboard.up("F3")
    assert focused(page) == "Live"
