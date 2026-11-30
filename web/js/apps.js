// Mock app behaviour: selected photo, call timer & toggles, Clock wizard, Display slider, and Calculator.
import { state, show } from './router.js';

const frame = document.getElementById('phone-frame');
const $ = id => document.getElementById(id);
const SCALES = [1, 1.15, 1.3, 1.45];
let callTimer = null, inCallTick = null, callSeconds = 1;

export function syncRangeVars(input) {
  if (!input) return;
  input.style.setProperty('--attr-min', input.min || 0);
  input.style.setProperty('--attr-max', input.max || 100);
  input.style.setProperty('--control-value', input.value);
}

document.querySelectorAll('input[type="range"].styled-range').forEach(sl => {
  syncRangeVars(sl);
  sl.addEventListener('input', () => syncRangeVars(sl));
});

// capture phase: runs before the router's click handler, so content is ready when the screen shows
frame.addEventListener('click', e => {
  const photo = e.target.closest('.gallery-photo');
  if (photo) state.sentPhoto = photo.dataset.photo;
  const contact = e.target.closest('[data-name]');
  if (contact) {
    $('chat-other-name').textContent = contact.dataset.name;
    $('chat-other-avatar').textContent = contact.dataset.name[0];
  }
  const chip = e.target.closest('[data-set]');
  if (chip) {
    const s = chip.dataset.set, i = s.indexOf(':');
    state.alarm[s.slice(0, i)] = s.slice(i + 1);
  }
  if (e.target.closest('[data-save-alarm]')) state.alarms.push({ ...state.alarm });
}, true);

const photoSvg = () => frame.querySelector(`#photo-${state.sentPhoto} svg`)?.cloneNode(true);
const summary = a => `${a.time} · ${a.repeat} · ${a.label}`;

function renderAlarms() {
  const rows = [{ time: '6:30 AM', repeat: 'Weekdays', label: 'Wake up' }, ...state.alarms];
  $('alarm-list').replaceChildren(...rows.map(a => {
    const row = Object.assign(document.createElement('div'), { className: 'row alarm-row' });
    row.append(
      Object.assign(document.createElement('span'), { className: 'alarm-time', textContent: a.time }),
      Object.assign(document.createElement('span'), { className: 'sub', textContent: `${a.repeat} · ${a.label}` })
    );
    return row;
  }));
}

document.addEventListener('screenshow', e => {
  const { screen, prev } = e.detail;
  if (prev === 'calling' && callTimer) { clearTimeout(callTimer); callTimer = null; }
  if (prev === 'in-call' && inCallTick) { clearInterval(inCallTick); inCallTick = null; }
  if (screen === 'preview') $('preview-img').replaceChildren(photoSvg() ?? '');
  if (screen === 'chat-sent') $('sent-img').replaceChildren(photoSvg() ?? '');
  if (screen === 'calling') callTimer = setTimeout(() => state.screen === 'calling' && show('in-call', 'forward'), 3000);
  if (screen === 'in-call') {
    callSeconds = 1;
    const timer = $('call-timer');
    if (timer) timer.textContent = '00:01';
    inCallTick = setInterval(() => {
      callSeconds++;
      if (timer) timer.textContent = `00:${String(callSeconds).padStart(2, '0')}`;
    }, 1000);
  }
  if (screen === 'display') {
    const sl = $('slider-text-size');
    sl.value = SCALES.indexOf(state.textScale) + 1;
    syncRangeVars(sl);
    const ro = $('scale-readout');
    if (ro) ro.textContent = `${Math.round(state.textScale * 100)}%`;
  }
  if (screen === 'alarms') renderAlarms();
  if (screen === 'review') $('alarm-summary').textContent = summary(state.alarm);
  if (screen === 'alarms-saved') $('saved-summary').textContent = summary(state.alarms.at(-1) ?? state.alarm);
});

$('slider-text-size').addEventListener('input', e => {
  state.textScale = SCALES[e.target.value - 1];
  frame.style.setProperty('--text-scale', state.textScale);
  syncRangeVars(e.target);
  const ro = $('scale-readout');
  if (ro) ro.textContent = `${Math.round(state.textScale * 100)}%`;
});

$('btn-mute')?.addEventListener('click', e => {
  const btn = e.currentTarget;
  btn.setAttribute('aria-pressed', String(btn.getAttribute('aria-pressed') !== 'true'));
});
$('btn-camera')?.addEventListener('click', e => {
  const btn = e.currentTarget;
  const off = btn.getAttribute('aria-pressed') !== 'true';
  btn.setAttribute('aria-pressed', String(off));
  const tile = $('self-tile');
  if (tile) {
    tile.classList.toggle('cam-off', off);
    tile.textContent = off ? 'Cam Off' : 'You';
  }
});

let calcExpr = '0';
$('calc-grid')?.addEventListener('click', e => {
  const k = e.target.closest('.calc-key')?.dataset.k;
  if (!k) return;
  if (k === 'C') calcExpr = '0';
  else if (k === '±') calcExpr = calcExpr.startsWith('-') ? calcExpr.slice(1) : '-' + calcExpr;
  else if (k === '=') {
    try { calcExpr = String(Function(`"use strict"; return (${calcExpr})`)()); } catch { calcExpr = '0'; }
  } else {
    calcExpr = calcExpr === '0' && /\d/.test(k) ? k : calcExpr + k;
  }
  const disp = $('calc-display');
  if (disp) disp.textContent = calcExpr.slice(0, 12);
});
