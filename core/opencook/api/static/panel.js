// The panel: standby screen (clock, Home Assistant, scale) and the cooking sheet.
// Plain script for the device WebView (Chrome 74): no modules, no optional chaining or nullish coalescing.
(() => {
  const $ = (id) => document.getElementById(id);
  const { Spring, Velocity, project, rubberband } = Motion;

  // ---------- Icons (24 × 24, stroked) ----------
  const cloud =
    '<path d="M7 15a4 4 0 0 1-.5-8 5.5 5.5 0 0 1 10.6 1.2A3.5 3.5 0 0 1 16.5 15z"/>';
  const ICONS = {
    cook: '<path d="M4 10h16v5a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5z"/><path d="M2 10h2M20 10h2"/><path d="M9 6.5c0-1.2 1.2-1.3 1.2-2.5M13.8 6.5c0-1.2 1.2-1.3 1.2-2.5"/>',
    recipes:
      '<path d="M5 5a2 2 0 0 1 2-2h11v15H7a2 2 0 0 0-2 2z"/><path d="M5 20a2 2 0 0 0 2 1h11v-3"/><path d="M9 7h5M9 10.5h5"/>',
    stats:
      '<path d="M4 20h16"/><rect x="5" y="12" width="3.2" height="5" rx="1"/><rect x="10.4" y="8" width="3.2" height="9" rx="1"/><rect x="15.8" y="4" width="3.2" height="13" rx="1"/>',
    settings:
      '<path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1"/><circle cx="15" cy="6" r="2"/><circle cx="9" cy="12" r="2"/><circle cx="17" cy="18" r="2"/>',
    down: '<path d="M6 9l6 6 6-6"/>',
    reverse: '<path d="M4 4v5h5"/><path d="M4.6 9A8 8 0 1 1 4 12"/>',
    scale:
      '<rect x="4" y="9" width="16" height="11" rx="3"/><path d="M7 9l1-4h8l1 4"/><path d="M9.5 15.5a2.5 2.5 0 0 1 5 0M12 15.5l1.2-1.6"/>',
    bulb: '<path d="M9 18h6M10 21h4"/><path d="M12 3a6 6 0 0 0-3.6 10.8c.6.5 1 1.2 1 2V16h5.2v-.2c0-.8.4-1.5 1-2A6 6 0 0 0 12 3z"/>',
    plug: '<path d="M9 3v5M15 3v5"/><path d="M6 8h12v3a6 6 0 0 1-12 0z"/><path d="M12 17v4"/>',
    fan: '<circle cx="12" cy="12" r="2"/><path d="M12 10c0-4 1-6 3.5-6S18 7 12 10zM14 12c4 0 6 1 6 3.5S17 18 14 12zM12 14c0 4-1 6-3.5 6S6 17 12 14zM10 12c-4 0-6-1-6-3.5S7 6 10 12z"/>',
    thermo:
      '<path d="M10 14.5V5a2 2 0 0 1 4 0v9.5a4 4 0 1 1-4 0z"/><path d="M12 9v7"/>',
    drop: '<path d="M12 3s6 6.3 6 11a6 6 0 0 1-12 0c0-4.7 6-11 6-11z"/>',
    door: '<path d="M6 21V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v17"/><path d="M3 21h18"/><path d="M14.5 12.5v.01"/>',
    motion:
      '<circle cx="13" cy="5" r="1.6"/><path d="M9 21l2.5-5.500L9 13l1.5-4.5 3.5 1 2 3h3"/><path d="M13 15l2 2v4"/>',
    person: '<circle cx="12" cy="8" r="3.5"/><path d="M5 20a7 7 0 0 1 14 0"/>',
    lock: '<rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>',
    bolt: '<path d="M13 3L5 13.5h6L10 21l8-10.500h-6z"/>',
    battery:
      '<rect x="3" y="8" width="16" height="9" rx="2"/><path d="M21 11v3M6.5 11v3M9.5 11v3"/>',
    leaf: '<path d="M5 19c0-9 5-14 15-14 0 10-5 15-14 14"/><path d="M5 19c3-4 6-6.5 10-9"/>',
    calendar:
      '<rect x="4" y="5" width="16" height="15" rx="2.5"/><path d="M4 10h16M8.5 3v4M15.5 3v4"/>',
    timer: '<circle cx="12" cy="13.5" r="7"/><path d="M12 13.500V10M10 3h4"/>',
    shade: '<path d="M4 4h16M6 4v12h12V4M6 8h12M6 12h12M12 16v4"/>',
    speaker:
      '<rect x="6" y="3" width="12" height="18" rx="2.5"/><circle cx="12" cy="14.5" r="3"/><path d="M12 7.500v.01"/>',
    scene: '<circle cx="12" cy="12" r="8"/><path d="M10.5 9l4.5 3-4.5 3z"/>',
    gauge: '<path d="M4.5 17a8 8 0 1 1 15 0"/><path d="M12 14l3.5-4.5"/>',
    alert: '<path d="M12 4l9 15.500H3z"/><path d="M12 10v4.500M12 17v.01"/>',
    dot: '<circle cx="12" cy="12" r="4"/>',
    sun: '<circle cx="12" cy="12" r="4"/><path d="M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.600L7 7M17 17l1.4 1.400M5.6 18.400L7 17M17 7l1.4-1.4"/>',
    moon: '<path d="M19 14.500A7.5 7.5 0 0 1 9.5 5a7.5 7.5 0 1 0 9.5 9.500z"/>',
    cloud: '<g transform="translate(0 2)">' + cloud + "</g>",
    partly:
      '<path d="M8 7.500a3.5 3.5 0 0 1 6.2-1.600M11 2.500V4M5.5 4.500l1 1M3.5 9.500H5"/><path d="M8.5 19a3.5 3.5 0 0 1-.4-7 5 5 0 0 1 9.6 1.100A3 3 0 0 1 17 19z"/>',
    rain: cloud + '<path d="M8.5 18l-1 3M12.5 18l-1 3M16.5 18l-1 3"/>',
    snow: cloud + '<path d="M8 19v.01M12 20.500v.01M16 19v.01"/>',
    storm: cloud + '<path d="M12.5 16.500l-2 3h3l-2 3"/>',
    fog: '<path d="M7 13a4 4 0 0 1-.5-8 5.5 5.5 0 0 1 10.6 1.200A3.5 3.5 0 0 1 16.5 13"/><path d="M4 17h16M6 20.500h12"/>',
    wind: '<path d="M3 9h10a2.5 2.5 0 1 0-2.5-2.500M3 13h15a2.5 2.5 0 1 1-2.5 2.500M3 17h7"/>',
  };
  const icon = (name) => ICONS[name] || ICONS.dot;
  document.querySelectorAll("svg[data-icon]").forEach((svg) => {
    svg.innerHTML = icon(svg.getAttribute("data-icon"));
  });

  // ---------- Values the dial steps through ----------
  const TIMES = [];
  for (let s = 5; s <= 60; s += 5) TIMES.push(s);
  for (let s = 90; s <= 600; s += 30) TIMES.push(s);
  for (let s = 660; s <= 3600; s += 60) TIMES.push(s);
  for (let s = 3900; s <= 5400; s += 300) TIMES.push(s);
  const TEMPS = [0];
  for (let t = 35; t <= 150; t += 5) TEMPS.push(t);
  const HOT_C = 80; // above this the device allows speed level 6 (shown as 3,0) at most
  const HOT_MAX_SPEED = 6;
  const SWEEP = 270; // degrees of the dial
  const ARC = 414.69; // length of that sweep at r = 88
  const CIRCLE = 552.92;
  const COLOR = { time: "#f5f5f7", temp: "#ff9f0a", speed: "#64d2ff" };
  const LABEL = { time: "Zeit", temp: "Temperatur", speed: "Stufe" };
  const MODE_NAME = {
    manual: "Manuell",
    keep_warm: "Warmhalten",
    knead: "Kneten",
  };
  const FAULTS = {
    1: "Der Deckel ist nicht richtig geschlossen.",
    2: "Der Topf fehlt oder sitzt nicht richtig.",
    3: "Die Netzspannung ist zu niedrig.",
    4: "Die Netzspannung ist zu hoch.",
    5: "Der Topfboden ist zu heiß.",
    13: "Der Deckel lässt sich nicht verriegeln.",
    14: "Der Deckel lässt sich nicht verriegeln.",
    29: "Die Waage meldet einen Fehler.",
  };

  const nearest = (list, value) =>
    list.reduce(
      (best, v, i) =>
        Math.abs(v - value) < Math.abs(list[best] - value) ? i : best,
      0,
    );
  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const clock = (s) =>
    `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`;
  const level = (l) => (l ? (l / 2).toFixed(1).replace(".", ",") : "aus");
  const degrees = (t) => (t ? `${t}°` : "aus");

  const S = {
    state: null,
    control: null,
    home: null,
    online: true,
    draft: {
      mode: "manual",
      time: nearest(TIMES, 300),
      temp: 0,
      speed: 0,
      reverse: false,
    },
    edits: {}, // changes to a running job that are not sent yet
    sel: "time",
    error: "",
    busy: false,
    dragging: false,
  };

  // ---------- What is going on ----------
  function phase() {
    const s = S.state;
    if (!s || !s.reachable) return "offline";
    if (s.fault || s.status === 8) return "error";
    return (
      { 1: "running", 10: "running", 3: "paused", 9: "locking", 11: "done" }[
        s.status
      ] || "idle"
    );
  }
  const active = () => ["running", "paused", "locking"].includes(phase());
  const job = () => (active() && S.control ? S.control.job : null);
  const mode = () => (job() ? job().mode : S.draft.mode);
  const raw = (key) =>
    S.state && S.state.raw && S.state.raw[key] != null
      ? S.state.raw[key]
      : null;

  // Index range a value may take in the current mode; null = fixed by the programme.
  function range(p) {
    const m = mode();
    if (p === "time") return [0, TIMES.length - 1];
    if (m === "knead") return null;
    if (p === "temp")
      return m === "keep_warm"
        ? [TEMPS.indexOf(60), TEMPS.indexOf(80)]
        : [0, TEMPS.length - 1];
    if (m === "keep_warm") return null;
    return [0, value("temp") > HOT_C ? HOT_MAX_SPEED : 20];
  }

  // Current index of a value: an unsent edit, else the running job, else the draft.
  function index(p) {
    if (S.edits[p] != null) return S.edits[p];
    const j = job();
    if (!j) return S.draft[p];
    if (p === "time")
      return nearest(
        TIMES,
        S.state.remaining_s != null ? S.state.remaining_s : j.duration_s,
      );
    if (p === "temp") return nearest(TEMPS, j.temp_c || 0);
    return j.speed_level || 0;
  }
  const value = (p) =>
    p === "time"
      ? TIMES[index("time")]
      : p === "temp"
        ? TEMPS[index("temp")]
        : index("speed");
  const reverse = () =>
    S.edits.reverse != null
      ? S.edits.reverse
      : job()
        ? job().reverse
        : S.draft.reverse;

  function fraction(p) {
    const r = range(p);
    if (!r) return 0;
    return r[1] > r[0] ? (index(p) - r[0]) / (r[1] - r[0]) : 0;
  }

  let flushTimer = 0;
  function setIndex(p, i) {
    const r = range(p);
    if (!r) return;
    i = clamp(Math.round(i), r[0], r[1]);
    if (i === index(p)) return;
    if (job()) {
      S.edits[p] = i;
      clearTimeout(flushTimer);
      flushTimer = setTimeout(flush, 700); // send once the hand has stopped
    } else {
      S.draft[p] = i;
    }
    // Hot food must not be thrown around: the speed follows the limit.
    if (p === "temp" && TEMPS[i] > HOT_C && index("speed") > HOT_MAX_SPEED)
      setIndex("speed", HOT_MAX_SPEED);
    render();
  }

  function setMode(m) {
    if (job()) return;
    const d = S.draft;
    d.mode = m;
    if (m === "keep_warm")
      Object.assign(d, {
        temp: TEMPS.indexOf(70),
        speed: 0,
        time: nearest(TIMES, 1800),
      });
    if (m === "knead")
      Object.assign(d, { temp: 0, speed: 0, time: nearest(TIMES, 180) });
    if (m === "manual") d.temp = 0;
    S.sel = "time";
    render();
  }

  // ---------- Talking to the core ----------
  async function request(path, method, body) {
    const init = { method: method || "GET", cache: "no-store" };
    if (body !== undefined) {
      init.body = JSON.stringify(body);
      init.headers = { "Content-Type": "application/json" };
    }
    const response = await fetch(path, init);
    if (response.status === 204) return null;
    const data = await response.json();
    if (!response.ok) {
      const detail = Array.isArray(data.detail)
        ? "Diese Werte sind nicht erlaubt."
        : data.detail;
      throw new Error(detail || `Fehler ${response.status}`);
    }
    return data;
  }

  let errorTimer = 0;
  function fail(message) {
    S.error = message;
    clearTimeout(errorTimer);
    errorTimer = setTimeout(() => {
      S.error = "";
      render();
    }, 6000);
    render();
  }

  async function act(path, method, body) {
    if (S.busy) return;
    S.busy = true;
    S.error = "";
    render();
    try {
      S.control = await request(`/api/control/${path}`, method || "POST", body);
    } catch (err) {
      fail(err.message);
    }
    S.busy = false;
    poll();
  }

  function draftJob() {
    const d = S.draft;
    const out = {
      mode: d.mode,
      duration_s: TIMES[d.time],
      name: MODE_NAME[d.mode],
    };
    out.source = S.control && S.control.panel ? "Display" : "Browser";
    if (d.mode === "manual") {
      out.temp_c = TEMPS[d.temp] || null;
      out.speed_level = d.speed || null;
      out.reverse = d.reverse && d.speed > 0;
    } else if (d.mode === "keep_warm") {
      out.temp_c = TEMPS[d.temp];
    }
    return out;
  }

  async function flush() {
    const e = S.edits;
    if (!job() || !Object.keys(e).length) return;
    if (S.busy) {
      flushTimer = setTimeout(flush, 300);
      return;
    }
    const change = {};
    if (e.time != null) change.duration_s = TIMES[e.time];
    if (e.temp != null) change.temp_c = TEMPS[e.temp];
    if (e.speed != null) change.speed_level = e.speed;
    if (e.reverse != null) change.reverse = e.reverse;
    await act("run", "PUT", change);
    S.edits = {};
    render();
  }

  let polling = false;
  async function poll() {
    if (polling) return;
    polling = true;
    try {
      const both = await Promise.all([
        request("/api/state"),
        request("/api/control"),
      ]);
      S.state = both[0];
      S.control = both[1];
      S.online = true;
    } catch (err) {
      S.online = false;
    }
    polling = false;
    render();
  }

  async function pollHome() {
    try {
      S.home = await request("/api/home");
    } catch (err) {
      /* keep the last tiles */
    }
    renderHome();
  }

  // ---------- Sheets: follow the finger, then settle where the flick was heading ----------
  const home = $("home");
  function makeSheet(el, onProgress) {
    const sheet = { el, open: false, height: 1 };
    const spring = new Spring(1, (y) => place(y), {
      damping: 1,
      response: 0.42,
    });
    // y: 0 = open, 1 × height = closed. Stored in pixels once measured.
    function place(y) {
      el.style.transform = `translateY(${y}px)`;
      onProgress(clamp(1 - y / sheet.height, 0, 1.05));
    }
    sheet.show = (velocity) => {
      sheet.height = el.offsetHeight + 40;
      if (el.style.visibility !== "visible") spring.jump(sheet.height); // at rest below the screen
      sheet.open = true;
      el.style.visibility = "visible";
      el.setAttribute("aria-hidden", "false");
      const flick = Math.abs(velocity || 0) > 400;
      spring.set(0, {
        velocity: velocity || 0,
        damping: flick ? 0.86 : 1,
        response: 0.42,
      });
    };
    sheet.hide = (velocity) => {
      sheet.open = false;
      el.setAttribute("aria-hidden", "true");
      spring.set(sheet.height, {
        velocity: velocity || 0,
        damping: 1,
        response: 0.36,
        onRest: () => {
          if (!sheet.open) el.style.visibility = "hidden";
        },
      });
    };
    sheet.drag = (handle) => {
      let start = null;
      const speed = new Velocity();
      handle.addEventListener("pointerdown", (e) => {
        start = {
          y: e.clientY,
          at: spring.value,
          moved: false,
          id: e.pointerId,
        };
        speed.samples = [];
        speed.add(e.clientY);
      });
      handle.addEventListener("pointermove", (e) => {
        if (!start || e.pointerId !== start.id) return;
        const dy = e.clientY - start.y;
        if (!start.moved && Math.abs(dy) < 8) return; // a tap on the header is not a drag
        if (!start.moved) {
          start.moved = true;
          handle.setPointerCapture(e.pointerId);
          start.y = e.clientY; // no jump when the drag begins
          start.at = spring.value; // from where it is now, even mid-animation
        }
        speed.add(e.clientY);
        const y = start.at + (e.clientY - start.y);
        spring.jump(y < 0 ? -rubberband(-y, sheet.height) : y);
      });
      const end = (e) => {
        if (!start || e.pointerId !== start.id) return;
        const moved = start.moved;
        start = null;
        if (!moved) return;
        const v = speed.get();
        const rest = spring.value + project(v);
        if (rest > sheet.height * 0.4) sheet.onDismiss(v);
        else sheet.show(v);
      };
      handle.addEventListener("pointerup", end);
      handle.addEventListener("pointercancel", end);
    };
    sheet.onDismiss = (v) => sheet.hide(v);
    return sheet;
  }

  // The home screen steps back as the cooking sheet comes up, 1:1 with the sheet.
  const cook = makeSheet($("cook"), (p) => {
    home.style.transform = `scale(${1 - 0.07 * p}) translateY(${-10 * p}px)`;
    home.style.opacity = String(1 - 0.55 * p);
  });
  cook.drag($("cook-grab"));
  const confirmSheet = makeSheet($("confirm"), (p) => {
    $("scrim").style.opacity = String(0.6 * Math.min(1, p));
    $("scrim").style.pointerEvents = p > 0.02 ? "auto" : "none";
  });

  function openCook() {
    cook.show();
    const first = $("p-time");
    if (document.documentElement.classList.contains("knob"))
      first.focus({ preventScroll: true });
  }
  function closeCook(velocity) {
    cook.hide(velocity);
    S.sel = "time";
    if (document.activeElement && $("cook").contains(document.activeElement))
      $("open-cook").focus({ preventScroll: true });
  }
  cook.onDismiss = closeCook;
  $("open-cook").addEventListener("click", openCook);
  $("pill").addEventListener("click", openCook);
  $("close-cook").addEventListener("click", () => closeCook());
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && cook.open && !confirmSheet.open) closeCook();
  });
  // The knob stays inside the layer that is on top.
  window.knobScope = () =>
    confirmSheet.open ? $("confirm") : cook.open ? $("cook") : home;

  // ---------- The dial ----------
  const dial = $("dial");
  const arcSpring = new Spring(0, drawArc, { damping: 1, response: 0.3 });
  const dialScale = new Spring(
    1,
    (s) => (dial.style.transform = `scale(${s})`),
    { damping: 0.8, response: 0.3 },
  );

  function drawArc(f) {
    const shown = clamp(f, -0.02, 1.02);
    $("arc").style.strokeDasharray = `${Math.max(0.01, ARC * shown)} ${CIRCLE}`;
    const a = ((135 + SWEEP * shown) * Math.PI) / 180;
    $("thumb").setAttribute("cx", 100 + 88 * Math.cos(a));
    $("thumb").setAttribute("cy", 100 + 88 * Math.sin(a));
  }

  // Turning: the arc's end travels exactly as far as the finger does around the centre.
  let turn = null;
  const angleAt = (e) => {
    const box = dial.getBoundingClientRect();
    return (
      (Math.atan2(
        e.clientY - box.top - box.height / 2,
        e.clientX - box.left - box.width / 2,
      ) *
        180) /
      Math.PI
    );
  };
  dial.addEventListener("pointerdown", (e) => {
    if (!range(S.sel)) return;
    dial.setPointerCapture(e.pointerId);
    turn = { angle: angleAt(e), f: fraction(S.sel), speed: new Velocity() };
    turn.speed.add(turn.f);
    S.dragging = true;
  });
  dial.addEventListener("pointermove", (e) => {
    if (!turn) return;
    const now = angleAt(e);
    let delta = now - turn.angle;
    if (delta > 180) delta -= 360;
    if (delta < -180) delta += 360;
    turn.angle = now;
    turn.f += delta / SWEEP;
    turn.speed.add(turn.f);
    const r = range(S.sel);
    const over = turn.f < 0 ? turn.f : turn.f > 1 ? turn.f - 1 : 0;
    // Past either end the arc gives a little and no more.
    arcSpring.jump(
      over ? (turn.f < 0 ? 0 : 1) + rubberband(over, 0.12) : turn.f,
    );
    setIndex(S.sel, r[0] + clamp(turn.f, 0, 1) * (r[1] - r[0]));
  });
  const endTurn = () => {
    if (!turn) return;
    const v = turn.speed.get();
    turn = null;
    S.dragging = false;
    arcSpring.set(fraction(S.sel), {
      velocity: v,
      damping: 0.8,
      response: 0.28,
    }); // settle into the detent
  };
  dial.addEventListener("pointerup", endTurn);
  dial.addEventListener("pointercancel", endTurn);
  dial.addEventListener(
    "wheel",
    (e) => {
      e.preventDefault();
      setIndex(S.sel, index(S.sel) + (e.deltaY < 0 ? 1 : -1));
    },
    { passive: false },
  );

  // The three values are range inputs: focusable for knob and keyboard, readable by screen readers.
  ["time", "temp", "speed"].forEach((p) => {
    const input = $(`p-${p}`);
    const tile = input.parentNode;
    input.addEventListener("focus", () => {
      S.sel = p;
      render();
    });
    input.addEventListener("input", () => {
      S.sel = p;
      setIndex(p, Number(input.value));
    });
    tile.addEventListener("click", () => {
      S.sel = p;
      render();
    });
    // nav.js marks the input while the knob is in adjust mode.
    new MutationObserver(() => {
      const on = input.hasAttribute("data-knob-adjust");
      tile.classList.toggle("adjust", on);
      dialScale.set(on ? 1.045 : 1);
    }).observe(input, {
      attributes: true,
      attributeFilter: ["data-knob-adjust"],
    });
  });

  document.querySelectorAll("#modes button").forEach((b) => {
    b.addEventListener("click", () => setMode(b.getAttribute("data-mode")));
  });
  $("reverse").addEventListener("click", () => {
    if (job()) {
      S.edits.reverse = !reverse();
      clearTimeout(flushTimer);
      flushTimer = setTimeout(flush, 400);
    } else {
      S.draft.reverse = !S.draft.reverse;
    }
    render();
  });
  $("tare").addEventListener("click", () => act("tare"));

  // ---------- Drawing the cooking sheet ----------
  function button(label, cls, onClick, first) {
    const b = document.createElement("button");
    b.type = "button";
    b.className = cls;
    b.textContent = label;
    b.disabled = S.busy;
    if (first) b.setAttribute("data-knob-first", "");
    b.addEventListener("click", onClick);
    return b;
  }

  let actionsKey = "";
  function renderActions(ph, pending) {
    const remote = S.control && !S.control.panel;
    const key = [ph, !!pending, remote, S.busy, startProblem()].join("|");
    if (key === actionsKey) return; // keep the buttons (and the knob's focus) while nothing changes
    const had = $("actions").contains(document.activeElement);
    actionsKey = key;
    const list = [];
    if (pending && remote) {
      list.push(
        button("Anfrage zurückziehen", "neutral", () =>
          act("pending", "DELETE"),
        ),
      );
    } else if (ph === "running" || ph === "locking") {
      list.push(button("Pause", "neutral", () => act("pause")));
      list.push(button("Stopp", "stop", () => act("stop")));
    } else if (ph === "paused") {
      list.push(button("Weiter", "go", () => act("resume")));
      list.push(button("Stopp", "stop", () => act("stop")));
    } else if (ph === "done" || ph === "error") {
      list.push(button("OK", "neutral", () => act("stop")));
    } else {
      const start = button(remote ? "Am Gerät starten" : "Start", "go", () =>
        act("start", "POST", draftJob()),
      );
      start.disabled = S.busy || !!startProblem();
      list.push(start);
    }
    $("actions").replaceChildren(...list);
    if (had && list.length) list[0].focus({ preventScroll: true });
  }

  function startProblem() {
    if (!S.online) return "Keine Verbindung zum OpenCook-Server.";
    if (S.control && !S.control.available)
      return "Lokale Steuerung ist noch nicht eingerichtet (Einstellungen).";
    if (phase() === "offline") return "Bimbi ist nicht erreichbar.";
    const d = S.draft;
    if (d.mode === "manual" && !TEMPS[d.temp] && !d.speed)
      return "Temperatur oder Stufe wählen.";
    return "";
  }

  function renderCook() {
    const ph = phase();
    const j = job();
    const pending = S.control ? S.control.pending : null;
    const temp = raw("temp_c");
    const rpm = raw("motor_rpm");
    const sel = range(S.sel) ? S.sel : "time";
    S.sel = sel;

    $("cook-title").textContent = j
      ? j.name || MODE_NAME[j.mode]
      : MODE_NAME[S.draft.mode] === "Manuell"
        ? "Kochen"
        : MODE_NAME[S.draft.mode];

    // Value tiles
    ["time", "temp", "speed"].forEach((p) => {
      const input = $(`p-${p}`);
      const tile = input.parentNode;
      const r = range(p);
      tile.classList.toggle("locked", !r);
      tile.classList.toggle("sel", p === sel);
      input.disabled = !r;
      if (r) {
        input.min = r[0];
        input.max = r[1];
        input.value = index(p);
      }
      $(`b-${p}`).style.transform = `scaleX(${fraction(p)})`;
    });
    const showsRemaining =
      j && S.edits.time == null && S.state.remaining_s != null;
    $("v-time").textContent = showsRemaining
      ? clock(S.state.remaining_s)
      : clock(value("time"));
    $("v-temp").textContent = range("temp") ? degrees(value("temp")) : "aus";
    $("v-speed").textContent =
      mode() === "knead"
        ? "Kneten"
        : range("speed")
          ? level(value("speed"))
          : "aus";
    $("p-time").setAttribute("aria-valuetext", $("v-time").textContent);
    $("p-temp").setAttribute("aria-valuetext", $("v-temp").textContent);
    $("p-speed").setAttribute("aria-valuetext", $("v-speed").textContent);

    // Dial
    let label = LABEL[sel];
    let big = $(`v-${sel}`).textContent;
    let sub = "";
    let f = fraction(sel);
    let color = COLOR[sel];
    if (sel === "temp" && value("temp") > 100) color = "#ff6a3d";
    if (sel === "time" && showsRemaining) {
      label = ph === "paused" ? "Pausiert" : "Restzeit";
      f = j.duration_s ? S.state.remaining_s / j.duration_s : 0;
    }
    if (sel === "time" && j) {
      const parts = [];
      if (j.temp_c) parts.push(`${temp != null ? temp : "–"} → ${j.temp_c} °C`);
      if (rpm) parts.push(`${rpm.toLocaleString("de-DE")} U/min`);
      sub = parts.join("  ·  ");
    } else if (sel === "temp" && j && temp != null) {
      sub = `im Topf ${temp} °C`;
    } else if (sel === "speed" && j && rpm != null) {
      sub = `${rpm.toLocaleString("de-DE")} U/min`;
    } else if (sel === "speed" && value("temp") > HOT_C) {
      sub = `über ${HOT_C} °C höchstens ${level(HOT_MAX_SPEED)}`;
    } else if (!j && temp != null && temp >= 45) {
      sub = `Topf noch ${temp} °C warm`;
    }
    if (ph === "locking") {
      label = "Einen Moment";
      big = "Deckel";
      sub = "wird verriegelt …";
    } else if (ph === "done") {
      label = "";
      big = "Fertig";
      sub = temp != null ? `${temp} °C im Topf` : "";
      f = 1;
      color = "#30d158";
    } else if (ph === "error") {
      label = "Fehler";
      big = String(S.state.fault || "!");
      color = "#ff453a";
      f = 0;
    }
    $("dial-label").textContent = label;
    $("dial-value").textContent = big;
    $("dial-value").classList.toggle("word", !/\d/.test(big) || ph === "error");
    $("dial-sub").textContent = sub;
    dial.style.setProperty("--c", color);
    dial.classList.toggle("locking", ph === "locking");
    $("thumb").style.opacity =
      range(sel) &&
      ph !== "done" &&
      ph !== "error" &&
      !(sel === "time" && showsRemaining)
        ? "1"
        : "0";
    if (!S.dragging) arcSpring.set(f);

    // Where the pot's temperature is on the scale while it heats towards the target
    const marker = $("actual");
    const heating = sel === "temp" && j && temp != null && range("temp");
    if (heating) {
      const r = range("temp");
      const at = clamp((nearest(TEMPS, temp) - r[0]) / (r[1] - r[0]), 0, 1);
      const a = ((135 + SWEEP * at) * Math.PI) / 180;
      marker.setAttribute("cx", 100 + 88 * Math.cos(a));
      marker.setAttribute("cy", 100 + 88 * Math.sin(a));
    }
    marker.style.opacity = heating ? "1" : "0";

    // Options
    document.querySelectorAll("#modes button").forEach((b) => {
      b.setAttribute(
        "aria-pressed",
        String(b.getAttribute("data-mode") === mode()),
      );
      b.disabled = !!j;
    });
    const canReverse = mode() === "manual";
    $("reverse").disabled = !canReverse;
    $("reverse").setAttribute("aria-pressed", String(canReverse && reverse()));
    const weight = raw("weight_g");
    $("weight").textContent =
      weight != null ? `${weight.toLocaleString("de-DE")} g` : "– g";
    $("tare").disabled =
      weight == null || S.busy || !(S.control && S.control.available);

    // Hint line: errors first, then what is waiting, then what is missing
    const remote = S.control && !S.control.panel;
    let hint = "";
    let bad = false;
    if (S.error) {
      hint = S.error;
      bad = true;
    } else if (ph === "error") {
      hint =
        FAULTS[S.state.fault] || `Das Gerät meldet Fehler ${S.state.fault}.`;
      bad = true;
    } else if (pending && remote) {
      hint = "Wartet auf die Bestätigung am Gerät.";
    } else if (!active() && ph !== "done") {
      hint = startProblem();
      if (!hint && remote)
        hint = "Gestartet wird erst nach Bestätigung am Gerät.";
    }
    $("hint").textContent = hint;
    $("hint").classList.toggle("bad", bad);

    renderActions(ph, pending);
  }

  // ---------- Requests from elsewhere, confirmed here ----------
  function describe(pending) {
    const parts = [];
    const j = pending.job;
    const c = pending.change;
    if (j) {
      parts.push(clock(j.duration_s));
      if (j.mode !== "manual") parts.push(MODE_NAME[j.mode]);
      if (j.temp_c) parts.push(`${j.temp_c} °C`);
      if (j.speed_level)
        parts.push(`Stufe ${level(j.speed_level)}${j.reverse ? " links" : ""}`);
    } else if (c) {
      if (c.duration_s != null) parts.push(clock(c.duration_s));
      if (c.temp_c != null)
        parts.push(c.temp_c ? `${c.temp_c} °C` : "Heizung aus");
      if (c.speed_level != null) parts.push(`Stufe ${level(c.speed_level)}`);
      if (c.reverse != null) parts.push(c.reverse ? "Linkslauf" : "Rechtslauf");
    }
    return parts.join("  ·  ");
  }
  const VERB = {
    start: "möchte starten",
    resume: "möchte fortsetzen",
    adjust: "möchte ändern",
  };
  let pendingKey = "";
  function renderConfirm() {
    const c = S.control;
    const pending = c && c.panel ? c.pending : null;
    if (!pending) {
      if (confirmSheet.open) {
        confirmSheet.hide();
        if (document.documentElement.classList.contains("knob"))
          (cook.open ? $("p-time") : $("open-cook")).focus({
            preventScroll: true,
          });
      }
      pendingKey = "";
      return;
    }
    const left = (new Date(pending.expires_at) - Date.now()) / 1000;
    $("confirm-bar").style.transform = `scaleX(${clamp(left / 120, 0, 1)})`;
    if (pending.expires_at === pendingKey) return;
    pendingKey = pending.expires_at;
    $("confirm-title").textContent =
      `${pending.source} ${VERB[pending.action]}`;
    $("confirm-what").textContent = describe(pending) || "den pausierten Lauf";
    $("confirm-yes").textContent =
      pending.action === "adjust"
        ? "Ändern"
        : pending.action === "resume"
          ? "Weiter"
          : "Starten";
    confirmSheet.show();
    $("confirm-no").focus({ preventScroll: true }); // a stray knob press must never start anything
  }
  $("confirm-no").addEventListener("click", () => act("pending", "DELETE"));
  $("confirm-yes").addEventListener("click", () => act("confirm"));

  // ---------- Notices from Home Assistant ----------
  let toastId = 0;
  function renderToast() {
    const m = S.control ? S.control.message : null;
    const toast = $("toast");
    if (!m) {
      toast.classList.remove("show");
      toastId = 0;
      return;
    }
    if (m.id === toastId) return;
    toastId = m.id;
    $("toast-title").textContent = m.title || "Home Assistant";
    $("toast-text").textContent = m.text;
    toast.hidden = false;
    void toast.offsetWidth; // start from the hidden state so it materialises
    toast.classList.add("show");
  }
  $("toast").addEventListener("click", () => act("message", "DELETE"));

  // ---------- Standby ----------
  const tiles = new Map(); // entity id → element, so a press is not interrupted by a refresh

  function tileFor(t) {
    const pressable = t.pressable;
    let el = tiles.get(t.entity_id);
    if (!el || (el.tagName === "BUTTON") !== pressable) {
      const fresh = document.createElement(pressable ? "button" : "div");
      if (pressable) fresh.type = "button";
      fresh.innerHTML =
        '<svg viewBox="0 0 24 24" aria-hidden="true"></svg><span class="badge"></span>' +
        '<span class="text"><span class="name"></span><span class="value"></span></span>';
      if (pressable) fresh.addEventListener("click", () => press(t.entity_id));
      if (el) el.replaceWith(fresh);
      el = fresh;
      tiles.set(t.entity_id, el);
    }
    el.className = `tile${t.active ? " on" : ""}${t.available ? "" : " gone"}${t.badge ? " reading" : ""}`;
    el.querySelector(".badge").textContent = t.badge || "";
    if (el.getAttribute("data-icon") !== t.icon) {
      el.setAttribute("data-icon", t.icon);
      el.firstChild.innerHTML = icon(t.icon);
    }
    const inName = t.domain === "calendar" || t.domain === "climate"; // long details go on the small line
    let shown =
      t.detail && !inName && t.domain !== "media_player"
        ? `${t.value} · ${t.detail}`
        : t.value;
    if (t.until)
      shown = clock(Math.max(0, (new Date(t.until) - Date.now()) / 1000));
    let name = t.name;
    if (inName && t.detail) name = `${t.name} · ${t.detail}`;
    if (t.domain === "media_player" && t.detail) shown = t.detail;
    el.querySelector(".name").textContent = name;
    el.querySelector(".value").textContent = shown;
    if (pressable) el.setAttribute("aria-pressed", String(t.active));
    return el;
  }

  async function press(entityId) {
    if (entityId === "opencook.scale") return act("tare");
    const t = S.home && S.home.tiles.find((x) => x.entity_id === entityId);
    if (
      t &&
      ["light", "switch", "fan", "input_boolean", "humidifier"].includes(
        t.domain,
      )
    ) {
      t.active = !t.active; // answer the finger now, the real state follows
      t.value = t.active ? "An" : "Aus";
      t.detail = null;
      renderHome();
    }
    try {
      await request("/api/home/press", "POST", { entity_id: entityId });
    } catch (err) {
      /* the next refresh shows the truth */
    }
    setTimeout(pollHome, 700);
  }

  function renderHome() {
    const h = S.home;
    const list = [];
    const weight = raw("weight_g");
    if (S.control && S.control.available && weight != null) {
      list.push({
        entity_id: "opencook.scale",
        domain: "opencook",
        icon: "scale",
        name: "Waage",
        value: `${weight.toLocaleString("de-DE")} g`,
        badge: "Tara",
        active: false,
        pressable: true,
        available: true,
      });
    }
    if (h && h.tiles) list.push(...h.tiles);
    const wanted = list.map(tileFor);
    const box = $("tiles");
    tiles.forEach((el, id) => {
      if (!wanted.includes(el)) {
        el.remove();
        tiles.delete(id);
      }
    });
    wanted.forEach((el, i) => {
      if (box.children[i] !== el) box.insertBefore(el, box.children[i] || null);
    });

    const w = h && h.weather;
    $("weather").hidden = !w;
    if (w)
      $("weather").innerHTML =
        `<svg viewBox="0 0 24 24" aria-hidden="true">${icon(w.icon)}</svg><b></b><span></span>`;
    if (w) {
      $("weather").querySelector("b").textContent = w.value;
      $("weather").querySelector("span").textContent = w.detail || "";
    }

    const hint = $("home-hint");
    let text = "";
    if (h && !h.configured)
      text =
        "Home Assistant verbinden, dann stehen hier Licht, Wetter und mehr.";
    else if (h && !h.reachable)
      text = `${h.error || "Home Assistant nicht erreichbar"}.`;
    else if (h && !h.tiles.length && !w)
      text = "Noch keine Entitäten ausgewählt.";
    hint.hidden = !text;
    if (text) hint.innerHTML = `${text} <a href="/settings">Einstellungen</a>`;
  }

  function renderStatus() {
    const ph = phase();
    const pill = $("pill");
    const j = job();
    let text = "Bereit";
    let cls = "ok";
    if (!S.online) [text, cls] = ["Server nicht erreichbar", "err"];
    else if (ph === "offline")
      [text, cls] = [S.state ? "Bimbi schläft" : "Verbinde …", ""];
    else if (ph === "error") [text, cls] = ["Fehler", "err"];
    else if (ph === "done") [text, cls] = ["Fertig", "ok"];
    else if (ph === "locking") [text, cls] = ["Deckel wird verriegelt", "run"];
    else if (ph === "paused") [text, cls] = ["Pausiert", "run"];
    else if (ph === "running") {
      const left =
        S.state.remaining_s != null ? clock(S.state.remaining_s) : "";
      const temp = j && j.temp_c ? `  ·  ${raw("temp_c")} °C` : "";
      [text, cls] = [`Kocht  ${left}${temp}`.trim(), "run"];
    }
    if (S.control && S.control.pending && !S.control.panel)
      text = "Wartet auf Bestätigung";
    pill.className = `pill ${cls}`;
    $("pill-text").textContent = text;

    // The room warms with the pot.
    const temp = raw("temp_c");
    const heat =
      active() && j && j.temp_c && temp != null
        ? clamp((temp - 30) / 70, 0.15, 1)
        : 0;
    $("glow-warm").style.opacity = String(heat);
    $("glow-done").style.opacity = ph === "done" ? "1" : "0";
  }

  function renderClock() {
    const now = new Date();
    $("time").textContent =
      `${now.getHours()}:${String(now.getMinutes()).padStart(2, "0")}`;
    $("date").textContent = now.toLocaleDateString("de-DE", {
      weekday: "long",
      day: "numeric",
      month: "long",
    });
  }

  function render() {
    renderStatus();
    renderCook();
    renderConfirm();
    renderToast();
  }

  // ---------- Go ----------
  renderClock();
  render();
  drawArc(0);
  poll();
  pollHome();
  setInterval(() => {
    renderClock();
    if (!document.hidden) poll();
    renderHome(); // scale weight and timers tick every second
  }, 1000);
  setInterval(() => {
    if (!document.hidden) pollHome();
  }, 5000);
  // Focusing something in an off-screen sheet (the knob does) would scroll the stage; it never scrolls.
  const stage = document.querySelector(".stage");
  stage.addEventListener("scroll", () => {
    stage.scrollTop = 0;
  });
  // Lets :active show on touch in older WebViews.
  document.addEventListener("touchstart", () => {}, { passive: true });
})();
