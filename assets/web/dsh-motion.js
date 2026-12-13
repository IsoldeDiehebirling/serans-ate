// SPDX-FileCopyrightText: 2026 DSH Go contributors
// SPDX-License-Identifier: AGPL-3.0-only
// Adapted from DSH Go by ccch1mneyyy, commit 17a677a78713d7f3e1a3f82024466d369383e2e0.
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/theme/page_transitions.dart#L253-L335
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/common/expand_reveal.dart#L32-L92
// Motion constants: CikeSeven, MIT: https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/ui/theme/motion.dart
// Modified 2026-12-03: translated from Flutter to Web Animations and DOM layout for Serans.

(() => {
  "use strict";

  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
  const reduce = () => reducedMotion.matches || document.documentElement.hasAttribute("data-reduce-motion");
  const pageAnimations = new WeakMap();
  const revealAnimations = new WeakMap();
  const glide = "cubic-bezier(0.32, 0.72, 0, 1)";

  function enterPage(element, direction = 1) {
    pageAnimations.get(element)?.cancel();
    if (reduce() || typeof element.animate !== "function") return null;

    const offset = direction === "back" || direction < 0 ? -100 : 100;
    const animation = element.animate(
      [{ transform: `translateX(${offset}%)` }, { transform: "translateX(0)" }],
      { duration: 300, easing: glide }
    );
    pageAnimations.set(element, animation);
    const stopForReducedMotion = () => {
      if (reducedMotion.matches) animation.cancel();
    };
    const forget = () => {
      if (pageAnimations.get(element) === animation) pageAnimations.delete(element);
      reducedMotion.removeEventListener?.("change", stopForReducedMotion);
    };
    reducedMotion.addEventListener?.("change", stopForReducedMotion);
    animation.addEventListener("finish", forget, { once: true });
    animation.addEventListener("cancel", forget, { once: true });
    return animation;
  }

  function cubicAt(progress, x1, y1, x2, y2) {
    if (progress === 0 || progress === 1) return progress;
    const component = (t, point1, point2) => {
      const rest = 1 - t;
      return 3 * rest * rest * t * point1 + 3 * rest * t * t * point2 + t * t * t;
    };
    let lower = 0;
    let upper = 1;
    for (let iteration = 0; iteration < 16; iteration += 1) {
      const midpoint = (lower + upper) / 2;
      if (component(midpoint, x1, x2) < progress) lower = midpoint;
      else upper = midpoint;
    }
    return component((lower + upper) / 2, y1, y2);
  }

  const sizeCurve = progress => cubicAt(progress, 0.645, 0.045, 0.355, 1);
  const fadeCurve = progress => cubicAt(Math.max(0, (progress - 0.3) / 0.7), 0, 0, 0.58, 1);

  function drawReveal(container, state) {
    const { content, progress, opacity, reverseSize } = state;
    const size = reverseSize ? 1 - sizeCurve(1 - progress) : sizeCurve(progress);
    // Only the visible height changes. Its contents retain their natural width and flow.
    container.style.height = `${content.offsetHeight * size}px`;
    content.style.opacity = `${opacity * fadeCurve(progress)}`;
  }

  function setExpanded(container, expanded, options = {}) {
    const content = container.firstElementChild;
    if (!content) return null;

    const previous = revealAnimations.get(container);
    if (previous) cancelAnimationFrame(previous.frame);
    const start = previous?.progress ?? (container.hidden ? 0 : 1);
    const target = expanded ? 1 : 0;
    const state = {
      content,
      progress: start,
      frame: null,
      originalHeight: previous?.originalHeight ?? container.style.height,
      originalOverflow: previous?.originalOverflow ?? container.style.overflow,
      originalOpacity: previous?.originalOpacity ?? content.style.opacity,
      opacity: previous?.opacity ?? Number(getComputedStyle(content).opacity),
      reverseSize: previous?.reverseSize ?? !expanded,
    };
    revealAnimations.set(container, state);

    const finish = (notify) => {
      if (revealAnimations.get(container) !== state) return;
      if (state.frame !== null) cancelAnimationFrame(state.frame);
      revealAnimations.delete(container);
      container.hidden = !expanded;
      container.style.height = state.originalHeight;
      container.style.overflow = state.originalOverflow;
      content.style.opacity = state.originalOpacity;
      if (notify) options.onFinish?.(expanded);
    };

    const duration = Number.isFinite(options.duration) ? Math.max(0, options.duration) : 280;
    const remaining = duration * Math.abs(target - start);
    if (reduce() || remaining === 0) {
      finish(true);
      return null;
    }

    container.hidden = false;
    container.style.overflow = "hidden";
    drawReveal(container, state);
    const startedAt = performance.now();
    const step = (time) => {
      const elapsed = Math.min(1, (time - startedAt) / remaining);
      if (elapsed >= 1 || reduce()) {
        finish(true);
        return;
      }
      state.progress = start + (target - start) * elapsed;
      drawReveal(container, state);
      state.frame = requestAnimationFrame(step);
    };
    state.frame = requestAnimationFrame(step);
    return { cancel: () => finish(false) };
  }

  window.SeransMotion = Object.freeze({ enterPage, setExpanded });
})();
