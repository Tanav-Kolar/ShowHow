// Phone hardware & OS surfaces: swipeable home pages, pull-down Control Center shade, Torch, Brightness, Dynamic Island.
import { state, go } from './router.js';
import { syncRangeVars } from './apps.js';

const $ = id => document.getElementById(id);
const frame = $('phone-frame'), pages = $('pages'), shade = $('shade');
const dots = [...document.querySelectorAll('.dots button')];

const today = new Date().toLocaleDateString(state.lang === 'hi' ? 'hi-IN' : 'en-IN', { weekday: 'long', day: 'numeric', month: 'long' });
document.querySelectorAll('[data-today]').forEach(el => { el.textContent = today; });

export function setIsland(mode = 'idle', label = '') {
  const di = $('dynamic-island'), txt = $('di-text');
  if (!di || !txt) return;
  di.classList.remove('active', 'listening', 'analyzing', 'recording');
  if (mode !== 'idle') {
    di.classList.add('active', mode);
    txt.textContent = label;
  } else if (state.screen === 'calling' || state.screen === 'in-call') {
    di.classList.add('active');
    txt.textContent = 'Priya · Video';
  }
}

// ---- home pages ----
let drag = null, dragged = false;
pages.addEventListener('pointerdown', e => {
  if (e.pointerType !== 'touch') drag = { x: e.clientX, left: pages.scrollLeft, dx: 0 };
});
window.addEventListener('pointermove', e => {
  if (!drag) return;
  drag.dx = e.clientX - drag.x;
  if (Math.abs(drag.dx) > 6) { dragged = true; pages.classList.add('dragging'); }
  if (dragged) pages.scrollLeft = drag.left - drag.dx;
});
window.addEventListener('pointerup', () => {
  if (!drag) return;
  const { left, dx } = drag;
  drag = null;
  pages.classList.remove('dragging');
  if (!dragged) return;
  const w = pages.clientWidth, last = pages.children.length - 1;
  const i = Math.min(last, Math.max(0, Math.round(left / w) + (dx < -50 ? 1 : dx > 50 ? -1 : 0)));
  pages.scrollTo({ left: i * w, behavior: 'smooth' });
  setTimeout(() => { dragged = false; });
});
pages.addEventListener('click', e => { if (dragged) { e.stopPropagation(); e.preventDefault(); } }, true);
pages.addEventListener('scroll', () => {
  const i = Math.round(pages.scrollLeft / pages.clientWidth);
  dots.forEach((d, n) => d.classList.toggle('on', n === i));
}, { passive: true });
dots.forEach(d => d.addEventListener('click', () => {
  pages.scrollTo({ left: Number(d.dataset.page) * pages.clientWidth, behavior: 'smooth' });
}));

// ---- shade: drag down from the status bar (or tap it); drag up or tap grab bar to close ----
let pull = null, swiped = false;
const isOpen = () => shade.classList.contains('open');
const setShade = open => {
  shade.classList.remove('pulling');
  shade.style.removeProperty('--pull');
  shade.classList.toggle('open', open);
};

frame.addEventListener('pointerdown', e => {
  const bar = !isOpen() && e.target.closest('#statusbar');
  const inside = isOpen() && e.target.closest('#shade') && !e.target.closest('input, button');
  if (bar || inside) pull = { y: e.clientY, dy: 0, bar };
});
window.addEventListener('pointermove', e => {
  if (!pull) return;
  pull.dy = e.clientY - pull.y;
  if (Math.abs(pull.dy) < 6) return;
  const h = shade.offsetHeight;
  shade.classList.add('pulling');
  shade.style.setProperty('--pull', (isOpen() ? Math.min(0, Math.max(-h, pull.dy)) : Math.min(h, Math.max(0, pull.dy))) + 'px');
});
window.addEventListener('pointerup', () => {
  if (!pull) return;
  const { dy, bar } = pull;
  pull = null;
  swiped = Math.abs(dy) >= 6;
  setTimeout(() => { swiped = false; });
  if (swiped) setShade(isOpen() ? dy > -60 : dy > 60);
  else if (bar) setShade(true);
});
shade.addEventListener('click', e => {
  if (swiped) { e.stopPropagation(); e.preventDefault(); return; }
  const tile = e.target.closest('.qs-tile');
  if (tile) {
    const next = tile.getAttribute('aria-pressed') !== 'true';
    tile.setAttribute('aria-pressed', String(next));
    if (tile.id === 'qs-torch') frame.classList.toggle('torch-on', next);
  } else if (e.target.closest('.sh-grab')) setShade(false);
}, true);
document.addEventListener('keydown', e => { if (e.key === 'Escape') setShade(false); });

$('qs-brightness')?.addEventListener('input', e => {
  frame.style.setProperty('--screen-brightness', Number(e.target.value) / 100);
  syncRangeVars(e.target);
});

$('hw-power')?.addEventListener('click', () => go('home'));
$('hw-mute')?.addEventListener('click', () => {
  setIsland('active', 'Silent');
  setTimeout(() => setIsland('idle'), 1400);
});

document.addEventListener('screenshow', e => {
  setShade(false);
  if (e.detail.screen === 'home') pages.scrollLeft = 0;
  setIsland('idle');
});
