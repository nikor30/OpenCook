// Motion for the panel: springs instead of timed animations, so anything on screen can be
// grabbed mid-flight and carries on from where it is, at the speed it had.
// Plain script for the device WebView (Chrome 74): no modules, no optional chaining or nullish coalescing.
const Motion = (() => {
  const mq = window.matchMedia
    ? window.matchMedia("(prefers-reduced-motion: reduce)")
    : null;
  const reduced = () => !!(mq && mq.matches);

  const active = new Set();
  let last = 0;
  function frame(now) {
    const dt = Math.min(0.05, (now - last) / 1000); // a dropped frame must not launch things
    last = now;
    active.forEach((spring) => spring.step(dt));
    if (active.size) requestAnimationFrame(frame);
  }

  // damping 1 = settles without overshoot; below 1 it bounces (only after a flick).
  // response = roughly how many seconds it takes to arrive.
  class Spring {
    constructor(value, onUpdate, options) {
      const o = options || {};
      this.value = value;
      this.target = value;
      this.velocity = 0;
      this.onUpdate = onUpdate;
      this.tune(o.damping === undefined ? 1 : o.damping, o.response || 0.35);
      this.onRest = null;
    }
    tune(damping, response) {
      this.k = Math.pow((2 * Math.PI) / response, 2);
      this.c = (4 * Math.PI * damping) / response;
    }
    // Move towards `target` from wherever the value is now. `velocity` (units per second) is the
    // speed the finger had at release, so drag and animation join without a seam.
    set(target, options) {
      const o = options || {};
      this.target = target;
      this.onRest = o.onRest || null;
      if (o.damping !== undefined || o.response !== undefined) {
        this.tune(o.damping === undefined ? 1 : o.damping, o.response || 0.35);
      }
      if (o.velocity !== undefined) this.velocity = o.velocity;
      if (reduced()) return this.jump(target, true);
      if (!active.size) {
        last = performance.now();
        requestAnimationFrame(frame);
      }
      active.add(this);
    }
    // Put the value somewhere without animating (while a finger is holding it).
    jump(value, rest) {
      active.delete(this);
      this.value = this.target = value;
      this.velocity = 0;
      this.onUpdate(value);
      if (rest && this.onRest) {
        const done = this.onRest;
        this.onRest = null;
        done();
      }
    }
    step(dt) {
      const h = 1 / 240;
      for (let t = 0; t < dt; t += h) {
        const a = -this.k * (this.value - this.target) - this.c * this.velocity;
        this.velocity += a * h;
        this.value += this.velocity * h;
      }
      const scale = Math.max(1, Math.abs(this.target));
      if (
        Math.abs(this.velocity) < 0.002 * scale &&
        Math.abs(this.value - this.target) < 0.0005 * scale
      ) {
        return this.jump(this.target, true);
      }
      this.onUpdate(this.value);
    }
  }

  // Where a flick would come to rest, as scroll views do it (exponential decay).
  function project(velocity, rate) {
    const d = rate || 0.998;
    return ((velocity / 1000) * d) / (1 - d);
  }

  // Past an edge, follow the finger less and less instead of stopping dead.
  function rubberband(overshoot, dimension) {
    const c = 0.55;
    return (overshoot * dimension * c) / (dimension + c * Math.abs(overshoot));
  }

  // Speed of the last ~100 ms of a drag, in units per second.
  class Velocity {
    constructor() {
      this.samples = [];
    }
    add(value) {
      const now = performance.now();
      this.samples.push({ t: now, v: value });
      while (this.samples.length > 2 && now - this.samples[0].t > 100)
        this.samples.shift();
    }
    get() {
      const s = this.samples;
      if (s.length < 2) return 0;
      const dt = (s[s.length - 1].t - s[0].t) / 1000;
      return dt > 0 ? (s[s.length - 1].v - s[0].v) / dt : 0;
    }
  }

  return { Spring, Velocity, project, rubberband, reduced };
})();
