// Mock app behaviour: which photo was picked, the call timer, and the text-size slider.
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
}, true);

const photoSvg = () => frame.querySelector(`#photo-${state.sentPhoto} svg`)?.cloneNode(true);

document.addEventListener('screenshow', e => {
  const { screen, prev } = e.detail;
  if (prev === 'calling' && callTimer) { clearTimeout(callTimer); callTimer = null; }
  if (screen === 'preview') $('preview-img').replaceChildren(photoSvg() ?? '');
  if (screen === 'chat-sent') $('sent-img').replaceChildren(photoSvg() ?? '');
  if (screen === 'calling') callTimer = setTimeout(() => state.screen === 'calling' && show('in-call'), 3000);
  if (screen === 'display') $('slider-text-size').value = SCALES.indexOf(state.textScale) + 1;
});

$('slider-text-size').addEventListener('input', e => {
  state.textScale = SCALES[e.target.value - 1];
  frame.style.setProperty('--text-scale', state.textScale);
});
