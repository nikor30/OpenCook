"""The device WebView is Chrome 74: no `?.`, `??` or `??=` in the static UI (syntax error kills the whole script)."""

import re
from pathlib import Path

STATIC = Path(__file__).parents[1] / "opencook" / "api" / "static"


def test_no_syntax_newer_than_chrome_74() -> None:
    hits = [
        f"{f.name}:{n}"
        for f in sorted(STATIC.glob("*.*"))
        if f.suffix in {".js", ".html"}
        for n, line in enumerate(f.read_text().splitlines(), 1)
        if re.search(r"\?\.|\?\?", line)
    ]
    assert not hits, hits


def test_replace_children_is_polyfilled() -> None:
    # Seiten nutzen replaceChildren (Chrome 86+); nav.js muss es für die Geräte-WebView nachrüsten.
    assert "Element.prototype.replaceChildren =" in (STATIC / "nav.js").read_text()
