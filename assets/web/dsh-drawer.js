// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-FileCopyrightText: 2026 DSH Go contributors
// SPDX-License-Identifier: AGPL-3.0-only
// Drawer recognizer adapted from PiPilot (CikeSeven, MIT) through DSH Go.
// Adapted from DSH Go by ccch1mneyyy, commit 17a677a78713d7f3e1a3f82024466d369383e2e0.
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/shell/drawer_drag.dart
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/shell/home_shell.dart#L149-L232
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/theme/motion.dart#L59-L139
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/THIRD_PARTY_NOTICES.md#pipilotmit
// Modified 2026-12-03: translated to DOM touch/pointer events for Serans.
// The history and quick panels share one recognizer, with a fixed direction for each drag.

(() => {
  "use strict";

  const edgeWidth = 24;
  const horizontalSlop = 8;
  const verticalSlop = 18;
  const minFlingSpeed = 50;
  const stopGap = 40;
  const sampleHorizon = 100;
  const maxSamples = 20;
  const glideX = 0.32;
  const glideY = 0.72;
  const preserveInput = 'input, textarea, select, dialog, [contenteditable]:not([contenteditable="false"]), [data-drawer-ignore]';
  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
  const reduce = () => reducedMotion.matches || document.documentElement.hasAttribute("data-reduce-motion");
  const clamp = value => Math.min(1, Math.max(0, value));

  function glide(progress) {
    let low = 0;
    let high = 1;
    for (let iteration = 0; iteration < 16; iteration += 1) {
      const middle = (low + high) / 2;
      const inverse = 1 - middle;
      const x = 3 * glideX * inverse * inverse * middle + middle ** 3;
      if (x < progress) low = middle;
      else high = middle;
    }
    const t = (low + high) / 2;
    const inverse = 1 - t;
    return 3 * glideY * inverse * inverse * t + 3 * inverse * t * t + t ** 3;
  }

  function fling(from, to, speed) {
    // Flutter's duration/bounce constructor, followed by its underdamped solution.
    const frequency = 2 * Math.PI / 0.5;
    const dampingRatio = 1 - 0.15;
    const decay = -dampingRatio * frequency;
    const angular = frequency * Math.sqrt(1 - dampingRatio ** 2);
    const position = from - to;
    const initialSpeed = (speed - decay * position) / angular;
    return seconds => {
      const offset = Math.exp(decay * seconds) *
        (position * Math.cos(angular * seconds) + initialSpeed * Math.sin(angular * seconds));
      return Math.abs(offset) < 0.001 ? to : to + offset;
    };
  }

  function releaseSpeed(samples) {
    // Like Flutter's VelocityTracker, fit a quadratic to recent samples with unit weights.
    // The slope at the newest point is the release speed, independent of earlier drag direction.
    const last = samples[samples.length - 1];
    let count = 0;
    let previousTime = last.time;
    let t1 = 0;
    let t2 = 0;
    let t3 = 0;
    let t4 = 0;
    let x0 = 0;
    let x1 = 0;
    let x2 = 0;
    for (let index = samples.length - 1; index >= 0; index -= 1) {
      const { x, time } = samples[index];
      if (last.time - time > sampleHorizon || previousTime - time > stopGap) break;
      const t = (time - last.time) / sampleHorizon;
      const offset = x - last.x;
      previousTime = time;
      count += 1;
      t1 += t;
      t2 += t ** 2;
      t3 += t ** 3;
      t4 += t ** 4;
      x0 += offset;
      x1 += t * offset;
      x2 += t ** 2 * offset;
    }
    if (count < 3) return 0;
    const middle = t1 * t4 - t3 * t2;
    const denominator = count * (t2 * t4 - t3 * t3) - t1 * middle + t2 * (t1 * t3 - t2 * t2);
    if (Math.abs(denominator) < 1e-12) return 0;
    const numerator = count * (x1 * t4 - t3 * x2) - x0 * middle + t2 * (t1 * x2 - x1 * t2);
    return numerator / denominator * 1000 / sampleHorizon;
  }

  function createPanel(shell, { drawer, trigger, close, onChange = () => {} }, name, direction) {
    let progress = 0;
    let visible = false;
    let target = 0;
    let frame = null;

    function paint(value, phase) {
      const nextVisible = phase !== "closed";
      progress = clamp(value);
      shell.style.setProperty("--" + name + "-progress", String(progress));
      shell.setAttribute("data-" + name + "-state", phase);
      if (nextVisible !== visible) {
        visible = nextVisible;
        shell.toggleAttribute("data-" + name + "-visible", visible);
        onChange(visible);
      }
    }

    function stopMotion() {
      if (frame !== null) cancelAnimationFrame(frame);
      frame = null;
    }

    function settle(next, speed = 0) {
      stopMotion();
      target = next;
      const phase = target ? "opening" : "closing";
      const finished = target ? "open" : "closed";
      if (progress === target || reduce()) {
        paint(target, finished);
        return;
      }
      const from = progress;
      const duration = target ? 340 : 240;
      const width = drawer.offsetWidth;
      const sampleFling = speed && width ? fling(from, target, speed / width) : null;
      const started = performance.now();
      paint(from, phase);
      const step = timestamp => {
        const elapsed = timestamp - started;
        const value = sampleFling ? sampleFling(elapsed / 1000) :
          elapsed >= duration ? target : from + (target - from) * glide(elapsed / duration);
        if (value === target || reduce()) {
          frame = null;
          paint(target, finished);
          return;
        }
        paint(value, phase);
        frame = requestAnimationFrame(step);
      };
      frame = requestAnimationFrame(step);
    }

    function finishDrag(speed) {
      const openingSpeed = speed * direction;
      if (Math.abs(openingSpeed) >= minFlingSpeed) {
        settle(openingSpeed > 0 ? 1 : 0, openingSpeed);
      } else {
        settle(progress >= 0.5 ? 1 : 0);
      }
    }

    shell.removeAttribute("data-" + name + "-visible");
    paint(0, "closed");
    return {
      drawer, trigger, close, settle, stopMotion, finishDrag,
      isOpen: () => visible,
      isOpening: () => target === 1,
      dragBy(delta) {
        const width = drawer.offsetWidth;
        if (width > 0) paint(progress + (delta * direction) / width, "dragging");
      },
      reset() {
        stopMotion();
        target = 0;
        paint(0, "closed");
      },
    };
  }

  function hasHorizontalScroller(element, shell) {
    for (let node = element; node && node !== shell; node = node.parentElement) {
      if (node.scrollWidth > node.clientWidth + 1 &&
          /^(auto|scroll|overlay)$/.test(window.getComputedStyle(node).overflowX)) return true;
    }
    return false;
  }

  function mount({ shell, drawer, scrim, trigger, close, onChange, right }) {
    const leftPanel = createPanel(shell, { drawer, trigger, close, onChange }, "drawer", 1);
    const rightPanel = right ? createPanel(shell, right, "quick", -1) : null;
    const activePanel = () => leftPanel.isOpen() ? leftPanel : rightPanel?.isOpen() ? rightPanel : null;
    let gesture = null;
    let ignoreClick = false;

    function closePanel(panel) {
      gesture = null;
      panel.settle(0);
    }

    function openPanel(panel) {
      gesture = null;
      const active = activePanel();
      if (active && active !== panel) active.reset();
      panel.settle(1);
    }

    function connect(panel) {
      const open = () => openPanel(panel);
      const close = () => closePanel(panel);
      panel.trigger?.addEventListener("click", open);
      panel.close?.addEventListener("click", close);
      return {
        open, close, isOpen: panel.isOpen,
        toggle: () => panel.isOpening() ? close() : open(),
      };
    }

    function start(kind, id, x, y, time, element) {
      if (gesture || element?.closest(preserveInput)) return;
      const active = activePanel();
      if (active) {
        if (!active.drawer.contains(element) && !scrim.contains(element)) return;
      } else if (!rightPanel) {
        const edge = x - shell.getBoundingClientRect().left;
        if (edge < 0 || edge > edgeWidth) return;
      }
      gesture = { kind, id, element, active, x, y, lastX: x, panel: null, samples: [{ x, time }] };
    }

    function note(sample, x, time) {
      sample.samples.push({ x, time });
      if (sample.samples.length > maxSamples) sample.samples.shift();
    }

    function move(sample, x, y, time, event) {
      note(sample, x, time);
      let delta = x - sample.lastX;
      sample.lastX = x;
      if (!sample.panel) {
        const horizontal = x - sample.x;
        const vertical = Math.abs(y - sample.y);
        if (vertical > verticalSlop && vertical > Math.abs(horizontal)) {
          gesture = null;
          return;
        }
        const distance = Math.abs(horizontal);
        if (distance < horizontalSlop || distance < vertical) return;
        const panel = sample.active || (horizontal > 0 ? leftPanel : rightPanel);
        // DSH Go requires strictly more than the touch slop to open its quick panel.
        if (panel && !sample.active && panel === rightPanel && distance === horizontalSlop) return;
        if (!panel || !event.cancelable || panel.drawer.offsetWidth === 0 ||
            hasHorizontalScroller(sample.element, shell)) {
          gesture = null;
          return;
        }
        sample.panel = panel;
        delta = horizontal;
        panel.stopMotion();
        if (document.activeElement?.matches(preserveInput)) document.activeElement.blur();
        if (sample.kind === "pointer" && event.isTrusted) shell.setPointerCapture?.(sample.id);
      }
      if (event.cancelable) event.preventDefault();
      sample.panel.dragBy(delta);
    }

    function end(sample, x, time, useSpeed = true) {
      gesture = null;
      if (!sample.panel) return;
      ignoreClick = true;
      const last = sample.samples[sample.samples.length - 1];
      if (x !== last.x) note(sample, x, time);
      const velocity = useSpeed && time - last.time <= stopGap ? releaseSpeed(sample.samples) : 0;
      sample.panel.finishDrag(velocity);
    }

    shell.addEventListener("touchstart", event => {
      ignoreClick = false;
      if (event.touches.length !== 1) {
        if (gesture?.kind === "touch") end(gesture, gesture.lastX, event.timeStamp, false);
        return;
      }
      const touch = event.changedTouches[0];
      start("touch", touch.identifier, touch.clientX, touch.clientY, event.timeStamp, touch.target);
    }, { passive: true });

    function onTouch(event) {
      const sample = gesture;
      if (sample?.kind !== "touch") return;
      const touch = Array.from(event.changedTouches).find(entry => entry.identifier === sample.id);
      if (!touch) {
        if (event.type === "touchcancel") end(sample, sample.lastX, event.timeStamp, false);
        return;
      }
      if (event.type === "touchmove") move(sample, touch.clientX, touch.clientY, event.timeStamp, event);
      else end(sample, touch.clientX, event.timeStamp, event.type !== "touchcancel");
    }

    shell.addEventListener("touchmove", onTouch, { passive: false });
    shell.addEventListener("touchend", onTouch, { passive: true });
    shell.addEventListener("touchcancel", onTouch, { passive: true });

    shell.addEventListener("pointerdown", event => {
      if (event.pointerType === "touch" || event.button !== 0) return;
      ignoreClick = false;
      start("pointer", event.pointerId, event.clientX, event.clientY, event.timeStamp, event.target);
    });

    function onPointer(event) {
      const sample = gesture;
      if (sample?.kind !== "pointer" || sample.id !== event.pointerId) return;
      if (event.type === "pointermove") move(sample, event.clientX, event.clientY, event.timeStamp, event);
      else end(sample, event.clientX, event.timeStamp, event.type !== "pointercancel");
    }

    window.addEventListener("pointermove", onPointer);
    window.addEventListener("pointerup", onPointer);
    window.addEventListener("pointercancel", onPointer);
    shell.addEventListener("click", event => {
      if (!ignoreClick || event.detail === 0) return;
      ignoreClick = false;
      event.preventDefault();
      event.stopImmediatePropagation();
    }, true);

    scrim.addEventListener("click", () => {
      const active = activePanel();
      if (active) closePanel(active);
    });
    return { ...connect(leftPanel), right: rightPanel ? connect(rightPanel) : null };
  }

  window.SeransDrawer = Object.freeze({ mount });
})();
