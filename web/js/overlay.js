// Draws the hand-drawn freehand highlight circle and curvish arrow in #guide-overlay.
// Every position comes from getBoundingClientRect(), never fixed coordinates.
import { profile } from './store.js';

const overlay = document.getElementById('guide-overlay');
const frame = document.getElementById('phone-frame');
const zoomWrap = document.getElementById('phone-zoom-wrap') ?? frame;
let target = null, queued = 0, paused = false;
const ZOOM = 1.5;

const LOOP_PATH = 'M 50 7 C 77 6, 94 23, 93 50 C 92 78, 74 94, 49 93 C 23 92, 7 75, 7 49 C 7 24, 25 8, 55 8 C 65 8, 73 11, 78 15';
const SHAFT_PATH = 'M 14 10 C 20 33, 34 45, 48 58';
const HEAD_PATH = 'M 36 55 C 42 57, 46 58, 49 60 C 48 54, 48 49, 49 44';

function draw() {
  queued = 0;
  overlay.replaceChildren();
  if (!target?.isConnected) return;
  const visual = target.querySelector('.tile') ?? target;
  const t = visual.getBoundingClientRect(), outer = target.getBoundingClientRect();
  const o = overlay.getBoundingClientRect(), f = frame.getBoundingClientRect();
  if (!t.width || !t.height || !o.width || !o.height) return;

  // Compensate for any active CSS transform scale (e.g. Zoom-to-Target)
  const sx = o.width / (overlay.offsetWidth || o.width);
  const sy = o.height / (overlay.offsetHeight || o.height);
  const ow = overlay.offsetWidth || o.width;
  const oh = overlay.offsetHeight || o.height;
  const pad = visual !== target ? 15 : 10;

  const x = Math.max(4, (t.left - o.left) / sx - pad);
  const y = Math.max(4, (t.top - o.top) / sy - pad);
  const w = Math.min(ow - 4, (t.right - o.left) / sx + pad) - x;
  const h = Math.min(oh - 4, (t.bottom - o.top) / sy + pad) - y;

  const ring = document.createElement('div');
  ring.className = 'g-ring';
  Object.assign(ring.style, { left: `${x}px`, top: `${y}px`, width: `${w}px`, height: `${h}px` });
  ring.innerHTML = `<svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
    <path class="sketch-outline sketch-draw" vector-effect="non-scaling-stroke" d="${LOOP_PATH}"/>
    <path class="sketch-main sketch-draw" vector-effect="non-scaling-stroke" d="${LOOP_PATH}"/>
  </svg>`;

  const cx = x + w / 2;
  const below = (t.top - f.top) / sy < 118;
  const fromRight = cx < ow * 0.48;
  const arrow = document.createElement('div');
  arrow.className = 'g-arrow' + (below ? ' up' : '');
  arrow.style.setProperty('--fx', fromRight ? '-1' : '1');
  arrow.style.setProperty('--fy', below ? '-1' : '1');
  arrow.innerHTML = `<svg viewBox="0 0 72 68" aria-hidden="true">
    <path class="sketch-outline sketch-draw" d="${SHAFT_PATH}"/>
    <path class="sketch-outline sketch-draw" d="${HEAD_PATH}"/>
    <path class="sketch-main sketch-draw" d="${SHAFT_PATH}"/>
    <path class="sketch-main sketch-draw" d="${HEAD_PATH}"/>
  </svg>`;

  const tipX = fromRight ? 23 : 49;
  const left = Math.min(ow - 76, Math.max(4, cx - tipX));
  const clearBottom = Math.max(y + h, (outer.bottom - o.top) / sy + 2);
  const top = below ? clearBottom : y - 64;
  Object.assign(arrow.style, { left: `${left}px`, top: `${top}px` });

  overlay.append(ring, arrow);
}

export function reposition() { if (!queued) queued = requestAnimationFrame(draw); }

function reveal(el) {
  const page = el.closest('.page');
  if (!page) return;
  const pages = page.parentElement, i = [...pages.children].indexOf(page);
  if (Math.round(pages.scrollLeft / pages.clientWidth) !== i) pages.scrollTo({ left: i * pages.clientWidth, behavior: 'instant' });
}

function applyZoom() {
  const on = profile.zoomToTarget && target?.isConnected && !paused;
  frame.classList.toggle('zoomed', !!on);
  if (!on) { zoomWrap.style.transform = ''; return; }
  const r = target.getBoundingClientRect(), w = zoomWrap.getBoundingClientRect();
  const s0 = w.width / (zoomWrap.offsetWidth || w.width) || 1;
  const dx = (r.left + r.width / 2 - w.left - w.width / 2) / s0;
  const dy = (r.top + r.height / 2 - w.top - w.height / 2) / s0;
  const maxX = (ZOOM - 1) * zoomWrap.offsetWidth / 2;
  const maxY = (ZOOM - 1) * zoomWrap.offsetHeight / 2;
  const tx = Math.max(-maxX, Math.min(maxX, -ZOOM * dx));
  const ty = Math.max(-maxY, Math.min(maxY, -ZOOM * dy));
  zoomWrap.style.transformOrigin = 'center center';
  zoomWrap.style.transform = `translate(${tx}px, ${ty}px) scale(${ZOOM})`;
  const t0 = performance.now();
  (function follow() { reposition(); if (performance.now() - t0 < 450) requestAnimationFrame(follow); })();
}

export function point(el) { target = el; reveal(el); applyZoom(); reposition(); }
export function clear() { target = null; applyZoom(); reposition(); }
export function setPaused(on) { paused = on; overlay.classList.toggle('paused', on); applyZoom(); }
document.addEventListener('profilechange', () => { applyZoom(); reposition(); });

window.addEventListener('resize', reposition);
new ResizeObserver(reposition).observe(frame);
zoomWrap.addEventListener('transitionend', e => { if (e.target === zoomWrap) reposition(); });
frame.addEventListener('scroll', reposition, true);
frame.addEventListener('input', reposition, true);
document.addEventListener('screenchange', reposition);
document.addEventListener('langchange', reposition);
