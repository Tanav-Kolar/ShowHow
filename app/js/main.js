import { state } from './router.js';
import './apps.js';
import './phone.js';

// Boot check: the ids the runtime contract requires must exist.
const REQUIRED = ['mic-button', 'text-intent-input', 'lang-toggle', 'phone-frame', 'guide-overlay', 'guide-caption', 'home-screen'];
const missing = REQUIRED.filter(id => !document.getElementById(id));
if (missing.length) console.error('missing required ids:', missing);

document.documentElement.lang = state.lang;
