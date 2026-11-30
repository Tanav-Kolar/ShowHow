// Mock app behaviour: which photo was picked, the call timer, the Clock wizard, and the text-size slider.
import { state, show } from './router.js';

const frame = document.getElementById('phone-frame');
const $ = id => document.getElementById(id);
const SCALES = [1, 1.15, 1.3, 1.45];
let callTimer = null;

// capture phase: runs before the router's click handler, so content is ready when the screen shows
frame.addEventListener('click', e => {
  const photo = e.target.closest('.gallery-photo');
  if (photo) state.sentPhoto = photo.dataset.photo;
  const contact = e.target.closest('[data-name]');
  if (contact) {
    $('chat-other-name').textContent = contact.dataset.name;
    $('chat-other-avatar').textContent = contact.dataset.name[0];
  }
  const chip = e.target.closest('[data-set]');            // a Clock wizard choice, "key:value"
  if (chip) {
    const s = chip.dataset.set, i = s.indexOf(':');
    state.alarm[s.slice(0, i)] = s.slice(i + 1);
  }
  if (e.target.closest('[data-save-alarm]')) state.alarms.push({ ...state.alarm });
}, true);

const photoSvg = () => frame.querySelector(`#photo-${state.sentPhoto} svg`)?.cloneNode(true);
const summary = a => `${a.time} · ${a.repeat} · ${a.label}`;

function renderAlarms() {
  const rows = [{ time: '6:30 AM', repeat: 'Mon–Fri', label: 'Uthna' }, ...state.alarms];   // the first one is a decoy that was already there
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
  if (screen === 'preview') $('preview-img').replaceChildren(photoSvg() ?? '');
  if (screen === 'chat-sent') $('sent-img').replaceChildren(photoSvg() ?? '');
  if (screen === 'calling') callTimer = setTimeout(() => state.screen === 'calling' && show('in-call'), 3000);
  if (screen === 'display') $('slider-text-size').value = SCALES.indexOf(state.textScale) + 1;
  if (screen === 'alarms') renderAlarms();
  if (screen === 'review') $('alarm-summary').textContent = summary(state.alarm);
  if (screen === 'alarms-saved') $('saved-summary').textContent = summary(state.alarms.at(-1) ?? state.alarm);
});

$('slider-text-size').addEventListener('input', e => {
  state.textScale = SCALES[e.target.value - 1];
  frame.style.setProperty('--text-scale', state.textScale);
});
