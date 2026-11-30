// The accessibility panel: six switches and the speaking speed, saved to the profile (showhow.access/1).
// Switches read straight from the profile where they act (forgive.js, engine.js, handsfree.js, overlay.js);
// the two that are pure styling become body classes here.
import { profile, saveProfile } from './store.js';

const SWITCHES = ['handsFreeHelp', 'forgivingTaps', 'zoomToTarget', 'largeCaptions', 'highContrast', 'vibrateOnStep'];
const $ = id => document.getElementById(id);

const applyStyle = () => {
  document.body.classList.toggle('big-cap', profile.largeCaptions);
  document.body.classList.toggle('hc', profile.highContrast);
};
const changed = () => { saveProfile(); applyStyle(); document.dispatchEvent(new CustomEvent('profilechange')); };

export function initAccess() {
  const panel = $('access-panel');
  const head = Object.assign(document.createElement('h2'), { className: 'panel-h', textContent: 'Madad ke vikalp / Accessibility' });
  const rows = SWITCHES.map(key => {
    const label = document.createElement('label');
    label.className = 'tgl';
    const box = Object.assign(document.createElement('input'), { type: 'checkbox', checked: profile[key] });
    box.setAttribute('role', 'switch');
    box.dataset.key = key;
    box.addEventListener('change', () => { profile[key] = box.checked; changed(); });
    label.append(box, Object.assign(document.createElement('span'), { className: 'tgl-t' }));
    label.lastChild.dataset.i18n = key;
    return label;
  });
  const pace = Object.assign(document.createElement('input'), { type: 'range', min: 0.6, max: 1.4, step: 0.05, id: 'pace-slider' });
  const paceRow = document.createElement('label');
  paceRow.className = 'tgl pace';
  paceRow.append(Object.assign(document.createElement('span'), { className: 'tgl-t' }), pace);
  paceRow.firstChild.dataset.i18n = 'speechPace';
  pace.addEventListener('input', () => { profile.speechPace = +pace.value; changed(); });

  const refresh = () => {   // "slower" by voice changes the profile too
    panel.querySelectorAll('input[data-key]').forEach(box => { box.checked = profile[box.dataset.key]; });
    pace.value = profile.speechPace;
  };
  refresh();
  applyStyle();
  panel.replaceChildren(head, ...rows, paceRow);
  panel.hidden = false;
  document.addEventListener('profilechange', refresh);
}
