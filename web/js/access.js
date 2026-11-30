// The accessibility panel & modal dialog wiring: six switches and speaking speed saved to showhow.access/1.
import { profile, saveProfile } from './store.js';
import { syncRangeVars } from './apps.js';

const SWITCHES = ['handsFreeHelp', 'forgivingTaps', 'zoomToTarget', 'largeCaptions', 'highContrast', 'vibrateOnStep'];
const $ = id => document.getElementById(id);

const applyStyle = () => {
  document.body.classList.toggle('big-cap', profile.largeCaptions);
  document.body.classList.toggle('hc', profile.highContrast);
};
const changed = () => { saveProfile(); applyStyle(); document.dispatchEvent(new CustomEvent('profilechange')); };

function initDialogs() {
  for (const dlg of document.querySelectorAll('dialog.sheet')) {
    if (!('closedBy' in HTMLDialogElement.prototype)) {
      let out = false;
      const outside = e => { const r = dlg.getBoundingClientRect(); return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom; };
      dlg.addEventListener('pointerdown', e => { out = outside(e); });
      dlg.addEventListener('pointerup', e => { if (out && outside(e)) dlg.close(); });
    }
    if (!('commandForElement' in HTMLButtonElement.prototype)) {
      dlg.querySelector('[command="close"]')?.addEventListener('click', () => dlg.close());
    }
  }
  if (!('commandForElement' in HTMLButtonElement.prototype)) {
    document.querySelectorAll('[command="show-modal"]').forEach(btn => {
      btn.addEventListener('click', () => $(btn.getAttribute('commandfor'))?.showModal());
    });
  }
}

export function initAccess() {
  initDialogs();
  const panel = $('access-panel');
  const nativeSwitch = 'switch' in HTMLInputElement.prototype;
  const rows = SWITCHES.map(key => {
    const label = document.createElement('label');
    label.className = 'tgl';
    const box = Object.assign(document.createElement('input'), { type: 'checkbox', checked: profile[key] });
    box.setAttribute('switch', '');
    box.setAttribute('role', 'switch');
    if (!nativeSwitch) box.classList.add('switch-fb');
    box.dataset.key = key;
    box.addEventListener('change', () => { profile[key] = box.checked; changed(); });
    label.append(Object.assign(document.createElement('span'), { className: 'tgl-t' }), box);
    label.firstChild.dataset.i18n = key;
    return label;
  });

  const pace = Object.assign(document.createElement('input'), {
    type: 'range', className: 'styled-range', min: 0.6, max: 1.4, step: 0.05, id: 'pace-slider'
  });
  const paceRow = document.createElement('label');
  paceRow.className = 'tgl pace';
  paceRow.append(Object.assign(document.createElement('span'), { className: 'tgl-t' }), pace);
  paceRow.firstChild.dataset.i18n = 'speechPace';
  pace.addEventListener('input', () => { profile.speechPace = +pace.value; syncRangeVars(pace); changed(); });

  const refresh = () => {
    panel.querySelectorAll('input[data-key]').forEach(box => { box.checked = profile[box.dataset.key]; });
    pace.value = profile.speechPace;
    syncRangeVars(pace);
  };
  refresh();
  applyStyle();
  panel.replaceChildren(...rows, paceRow);
  panel.hidden = false;
  document.addEventListener('profilechange', refresh);
}
