// Shared tab navigation. Each page has <nav id="tabs"></nav> and loads this script.
// Geräte-WebView ist Chrome 74: replaceChildren kam erst mit Chrome 86 (nav.js lädt auf jeder Seite zuerst).
if (!Element.prototype.replaceChildren) {
  Element.prototype.replaceChildren = function (...nodes) {
    this.textContent = "";
    this.append(...nodes);
  };
}
(() => {
  const ICONS = {
    recipes:
      '<path d="M5 5a2 2 0 0 1 2-2h11v15H7a2 2 0 0 0-2 2z"/><path d="M5 20a2 2 0 0 0 2 1h11v-3"/><path d="M9 7h5M9 10.5h5"/>',
    live: '<path d="M4 10h16v5a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5z"/><path d="M2 10h2M20 10h2"/><path d="M9 6.5c0-1.2 1.2-1.3 1.2-2.5M13.8 6.5c0-1.2 1.2-1.3 1.2-2.5"/>',
    stats:
      '<path d="M4 20h16"/><rect x="5" y="12" width="3.2" height="5" rx="1"/><rect x="10.4" y="8" width="3.2" height="9" rx="1"/><rect x="15.8" y="4" width="3.2" height="13" rx="1"/>',
    settings:
      '<path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1"/><circle cx="15" cy="6" r="2"/><circle cx="9" cy="12" r="2"/><circle cx="17" cy="18" r="2"/>',
  };
  const TABS = [
    { href: "/", icon: "live", label: "Start" },
    {
      href: "/recipes",
      icon: "recipes",
      label: "Rezepte",
      also: ["/recipes/edit", "/cook"],
    },
    { href: "/stats", icon: "stats", label: "Statistik" },
    { href: "/settings", icon: "settings", label: "Einstellungen" },
  ];
  const nav = document.getElementById("tabs");
  if (!nav) return; // the panel has its own dock
  nav.className = "tabs";
  nav.setAttribute("aria-label", "Bereiche");
  nav.innerHTML = TABS.map(
    (t) =>
      `<a class="tab" href="${t.href}"${location.pathname === t.href || (t.also || []).includes(location.pathname) ? ' aria-current="page"' : ""}>` +
      `<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" ` +
      `stroke-linecap="round" stroke-linejoin="round">${ICONS[t.icon]}</svg>` +
      `<span>${t.label}</span></a>`,
  ).join("");
})();

// Drehknopf des Geräts (Kernel-Device "EncodeKey"): kommt als Taste F3 = rechts, F4 = links,
// F5 = drücken. Drehen bewegt den Fokus; Drücken aktiviert. Auf Zahl/Schieberegler schaltet Drücken
// in den Einstellmodus, in dem Drehen den Wert ändert (z. B. Temperatur), erneutes Drücken verlässt ihn.
(() => {
  const FOCUSABLE =
    'a[href],button:not([disabled]),input:not([disabled]):not([type="hidden"]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])';
  const ADJUSTABLE = 'input[type="number"],input[type="range"]';
  const fire = (el, type) =>
    el.dispatchEvent(new Event(type, { bubbles: true }));

  const KNOB_KEYS = ["F3", "F4", "F5"];
  // Nur Standardaktion unterdrücken (F5 = neu laden); ausgewertet wird auf keyup, weil die
  // Geräte-WebView (Chrome 74) das keydown von F3 verschluckt – keyup kommt immer an.
  document.addEventListener("keydown", (e) => {
    if (KNOB_KEYS.includes(e.key)) e.preventDefault();
  });

  document.addEventListener("keyup", (e) => {
    const step = { F3: 1, F4: -1 }[e.key];
    if (!step && e.key !== "F5") return;
    e.preventDefault();
    document.documentElement.classList.add("knob");
    const el = document.activeElement;

    if (e.key === "F5") {
      if (el && el.matches(ADJUSTABLE)) {
        el.toggleAttribute("data-knob-adjust");
        if (!el.hasAttribute("data-knob-adjust")) fire(el, "change");
      } else if (el && el !== document.body) {
        el.click();
      }
      return;
    }

    if (el && el.hasAttribute("data-knob-adjust")) {
      step > 0 ? el.stepUp() : el.stepDown();
      fire(el, "input");
      return;
    }

    // A page with layers (the panel's sheets) keeps the knob inside the top one via knobScope.
    const scope = window.knobScope ? window.knobScope() : document;
    const items = [...scope.querySelectorAll(FOCUSABLE)].filter(
      (x) => x.offsetParent !== null,
    );
    if (!items.length) return;
    const i = items.indexOf(el);
    if (i < 0) {
      // Nothing focused yet: start at the layer's main control, not at whatever comes first.
      const first = [...scope.querySelectorAll("[data-knob-first]")].find((x) =>
        items.includes(x),
      );
      (first || items[step > 0 ? 0 : items.length - 1]).focus();
      return;
    }
    items[(i + step + items.length) % items.length].focus();
  });

  // Fokus verlassen beendet den Einstellmodus (z. B. nach Touch woanders).
  document.addEventListener("pointerdown", () =>
    document.documentElement.classList.remove("knob"),
  );
  document.addEventListener(
    "focusout",
    (e) =>
      e.target.removeAttribute && e.target.removeAttribute("data-knob-adjust"),
  );
})();
