// Draws the highlight ring and arrow in #guide-overlay. Every position comes from getBoundingClientRect(),
// never from fixed coordinates, so it follows the target through resizes, text-size changes and scrolling.
const overlay = document.getElementById('guide-overlay');
const frame = document.getElementById('phone-frame');
import { profile } from './store.js';
let target = null, queued = 0, paused = false;
const ZOOM = 1.6;

const ARROW = '<svg viewBox="0 0 48 48" aria-hidden="true"><path d="M24 44L8 24h10V4h12v20h10z"/></svg>';   // points down

function draw() {
  queued = 0;
  overlay.replaceChildren();
  if (!target?.isConnected) return;
  const t = target.getBoundingClientRect(), o = overlay.getBoundingClientRect(), f = frame.getBoundingClientRect();
  if (!t.width || !t.height) { console.warn('guide: target has no size', target.dataset.shId); return; }
  // zoom-to-target scales the phone, so screen measurements are divided back into the overlay's own pixels
  const s = f.width / frame.offsetWidth || 1, ow = overlay.offsetWidth;
  const pad = 8, y = (t.top - o.top) / s - pad, h = t.height / s + pad * 2;
  // full-width targets (list rows, big buttons) would push the ring past the phone's edge, so keep it inside
  const x = Math.max(2, (t.left - o.left) / s - pad), w = Math.min(ow - 2, (t.right - o.left) / s + pad) - x;

  const ring = document.createElement('div');
  ring.className = 'g-ring' + (getComputedStyle(target).borderRadius === '50%' ? ' round' : '');
  Object.assign(ring.style, { left: `${x}px`, top: `${y}px`, width: `${w}px`, height: `${h}px` });

  const below = (t.top - f.top) / s < 96;   // too close to the top: put the arrow underneath, pointing up
  const arrow = document.createElement('div');
  arrow.className = 'g-arrow' + (below ? ' up' : '');
  arrow.innerHTML = ARROW;
  const left = Math.min(ow - 52, Math.max(4, x + w / 2 - 24));   // keep the arrow inside the phone
  Object.assign(arrow.style, { left: `${left}px`, top: `${below ? y + h + 12 : y - 12 - 48}px` });

  overlay.append(ring, arrow);
}

export function reposition() { if (!queued) queued = requestAnimationFrame(draw); }

// A target on the second home page is out of sight; flip to its page first (a page flip, not a tap).
function reveal(el) {
  const page = el.closest('.page');
  if (!page) return;
  const pages = page.parentElement, i = [...pages.children].indexOf(page);
  if (Math.round(pages.scrollLeft / pages.clientWidth) !== i) pages.scrollTo({ left: i * pages.clientWidth, behavior: 'instant' });
}

// Zoom to target: scale the phone about 1.6x so the target sits in the middle, easing in and back out (CSS transition).
// The shift is clamped so the zoomed phone always still covers the space it normally fills.
function applyZoom() {
  const on = profile.zoomToTarget && target?.isConnected && !paused;
  frame.classList.toggle('zoomed', !!on);
  if (!on) { frame.style.transform = ''; return; }
  const f = frame.getBoundingClientRect(), r = target.getBoundingClientRect(), s0 = f.width / frame.offsetWidth || 1;
  // the target's offset from the phone's centre in the phone's own pixels, whatever zoom it is at right now
  const dx = (r.left + r.width / 2 - f.left - f.width / 2) / s0, dy = (r.top + r.height / 2 - f.top - f.height / 2) / s0;
  const maxX = (ZOOM - 1) * frame.offsetWidth / 2, maxY = (ZOOM - 1) * frame.offsetHeight / 2;
  const tx = Math.max(-maxX, Math.min(maxX, -ZOOM * dx)), ty = Math.max(-maxY, Math.min(maxY, -ZOOM * dy));
  frame.style.transform = `translate(${tx}px, ${ty}px) scale(${ZOOM})`;
  const t0 = performance.now();   // keep the ring on the target while the phone is still moving
  (function follow() { reposition(); if (performance.now() - t0 < 500) requestAnimationFrame(follow); })();
}

export function point(el) { target = el; reveal(el); applyZoom(); reposition(); }
export function clear() { target = null; applyZoom(); reposition(); }
export function setPaused(on) { paused = on; overlay.classList.toggle('paused', on); applyZoom(); }
document.addEventListener('profilechange', () => { applyZoom(); reposition(); });

window.addEventListener('resize', reposition);
new ResizeObserver(reposition).observe(frame);
frame.addEventListener('scroll', reposition, true);
frame.addEventListener('input', reposition, true);   // the text-size slider moves everything
document.addEventListener('screenchange', reposition);
document.addEventListener('langchange', reposition);
