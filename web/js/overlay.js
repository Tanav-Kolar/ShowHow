// Draws the highlight ring and arrow in #guide-overlay. Every position comes from getBoundingClientRect(),
// never from fixed coordinates, so it follows the target through resizes, text-size changes and scrolling.
const overlay = document.getElementById('guide-overlay');
const frame = document.getElementById('phone-frame');
let target = null, queued = 0;

const ARROW = '<svg viewBox="0 0 48 48" aria-hidden="true"><path d="M24 44L8 24h10V4h12v20h10z"/></svg>';   // points down

function draw() {
  queued = 0;
  overlay.replaceChildren();
  if (!target?.isConnected) return;
  const t = target.getBoundingClientRect(), o = overlay.getBoundingClientRect(), f = frame.getBoundingClientRect();
  if (!t.width || !t.height) { console.warn('guide: target has no size', target.dataset.shId); return; }
  const pad = 8, y = t.top - o.top - pad, h = t.height + pad * 2;
  // full-width targets (list rows, big buttons) would push the ring past the phone's edge, so keep it inside
  const x = Math.max(2, t.left - o.left - pad), w = Math.min(o.width - 2, t.right - o.left + pad) - x;

  const ring = document.createElement('div');
  ring.className = 'g-ring' + (getComputedStyle(target).borderRadius === '50%' ? ' round' : '');
  Object.assign(ring.style, { left: `${x}px`, top: `${y}px`, width: `${w}px`, height: `${h}px` });

  const below = t.top - f.top < 96;   // too close to the top: put the arrow underneath, pointing up
  const arrow = document.createElement('div');
  arrow.className = 'g-arrow' + (below ? ' up' : '');
  arrow.innerHTML = ARROW;
  const left = Math.min(o.width - 52, Math.max(4, x + w / 2 - 24));   // keep the arrow inside the phone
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

export function point(el) { target = el; reveal(el); reposition(); }
export function clear() { target = null; reposition(); }
export const setPaused = on => overlay.classList.toggle('paused', on);

window.addEventListener('resize', reposition);
new ResizeObserver(reposition).observe(frame);
frame.addEventListener('scroll', reposition, true);
frame.addEventListener('input', reposition, true);   // the text-size slider moves everything
document.addEventListener('screenchange', reposition);
document.addEventListener('langchange', reposition);
