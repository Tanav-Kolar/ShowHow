import './router.js';
import './forgive.js';   // before apps.js: its capture listener has to see a tap first
import './apps.js';
import './phone.js';
import { initLang } from './i18n.js';
import { loadGraph, initEngine } from './engine.js';
import { loadPresets, allLessons, renderList, initIntent } from './lessons.js';
import { initTeach } from './teach.js';
import { initMic } from './mic.js';
import { initAccess } from './access.js';
import { initHandsFree } from './handsfree.js';
import { checkHealth } from './ai.js';
import { validate } from './validate.js';

// Boot check: the ids the runtime contract requires must exist, once each.
const REQUIRED = ['phone-frame', 'home-screen', 'guide-overlay', 'guide-caption', 'mic-button', 'text-intent-input', 'lang-toggle',
  'teach-toggle', 'record-button', 'lesson-review', 'lesson-list', 'ai-status', 'access-panel', 'handsfree-indicator'];
const ids = [...document.querySelectorAll('[id]')].map(el => el.id);
const missing = REQUIRED.filter(id => !ids.includes(id));
const dupes = ids.filter((id, i) => ids.indexOf(id) !== i);
if (missing.length) console.error('missing required ids:', missing);
if (dupes.length) console.error('duplicate ids:', dupes);

initEngine();
initAccess();   // before initLang, so the switch labels get translated
initLang();
initIntent();
initTeach();
initMic();
initHandsFree();
try {
  const graph = await loadGraph();
  await loadPresets();
  renderList();
  validate(graph, allLessons());
} catch (err) {
  console.error('could not load the screen graph or lessons:', err);
}
checkHealth();
navigator.serviceWorker?.register('/sw.js').catch(err => console.warn('offline mode unavailable:', err));
