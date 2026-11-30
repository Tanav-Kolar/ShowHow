// Forgiving taps: a tap that lands just outside the highlighted target is forwarded to it, as if the user had hit it.
// This is the only place the app calls .click(), and only inside a real user tap (event.isTrusted).
// It must register before apps.js so a near-miss never triggers the app behind it first.
import { profile } from './store.js';
import { guideTarget } from './engine.js';

document.getElementById('phone-frame').addEventListener('click', e => {
  if (!e.isTrusted || !profile.forgivingTaps) return;
  const target = guideTarget();
  if (!target) return;
  const r = target.getBoundingClientRect(), pad = profile.tapZonePadding;
  const inside = e.clientX >= r.left && e.clientX <= r.right && e.clientY >= r.top && e.clientY <= r.bottom;
  const near = e.clientX >= r.left - pad && e.clientX <= r.right + pad && e.clientY >= r.top - pad && e.clientY <= r.bottom + pad;
  if (inside || !near) return;   // on the target already, or too far away: normal behaviour
  e.stopImmediatePropagation();
  e.preventDefault();
  target.click();
}, true);
