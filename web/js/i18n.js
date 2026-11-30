// UI strings, the reassurance lines and the language toggle. Lesson captions come from lesson data, not from here.
import { state } from './router.js';

export const STR = {
  banner: { en: 'Practice mode — this is a demo app, nothing is sent.', hi: 'अभ्यास मोड — यह डेमो ऐप है, कुछ भी भेजा नहीं जाता।' },
  idle: { en: 'What would you like to do on your phone?', hi: 'आप फ़ोन पर क्या करना चाहते हैं?' },
  placeholder: { en: 'Or type what you want to do', hi: 'या लिखिए कि क्या करना है' },
  go: { en: 'Go', hi: 'चलिए' },
  lessons: { en: 'Lessons', hi: 'पाठ' },
  step: { en: 'Step {n} of {total}', hi: 'चरण {n} / {total}' },
  replay: { en: 'Say it again', hi: 'फिर से सुनाएं' },
  play: { en: 'Play', hi: 'चलाएं' },
  edit: { en: 'Edit', hi: 'बदलें' },
  teachOn: { en: 'Switch back to Learn mode first.', hi: 'पहले सीखने वाले मोड में वापस जाइए।' },
  preset: { en: 'Preset', hi: 'पहले से बना' },
  family: { en: 'Recorded by family', hi: 'परिवार ने रिकॉर्ड किया' },
  unmatched: { en: "I can't teach that yet. Pick one of these:", hi: 'यह अभी मैं नहीं सिखा सकता। इनमें से चुनिए:' },
  doneSub: { en: 'You finished: {title}', hi: 'आपने पूरा किया: {title}' },
  repeat: { en: 'Do it again', hi: 'फिर से करें' },
  close: { en: 'Done', hi: 'ठीक है' },
  famNote: { en: 'Papa ne khud kiya ✓ — {title}', hi: 'Papa ne khud kiya ✓ — {title}' },   // the spec's fixed wording
  pinotp: {
    en: 'Showhow kabhi PIN ya OTP nahi poochta. Ise kisi ko na batayein.',
    hi: 'Showhow kabhi PIN ya OTP nahi poochta. Ise kisi ko na batayein.'
  }
};

const REASSURE = {
  en: ['No problem, let me show you.', "That's okay. Let's look again.", 'Nothing has gone wrong.'],
  hi: ['कोई बात नहीं, मैं दिखाता हूँ।', 'ठीक है, चलिए फिर से देखते हैं।', 'कुछ ग़लत नहीं हुआ।']
};
let turn = 0;
export const pickReassure = () => { const set = REASSURE[state.lang] ?? REASSURE.en; return set[turn++ % set.length]; };

export const t = (key, vars = {}) =>
  (STR[key]?.[state.lang] ?? STR[key]?.en ?? key).replace(/\{(\w+)\}/g, (_, k) => vars[k] ?? '');
export const L = obj => obj?.[state.lang] ?? obj?.en ?? '';   // pick from a { hi, en } pair

function applyStatic() {
  document.querySelectorAll('[data-i18n]').forEach(el => { el.textContent = t(el.dataset.i18n); el.lang = state.lang; });
  document.querySelectorAll('[data-i18n-ph]').forEach(el => { el.placeholder = t(el.dataset.i18nPh); });
  document.querySelector('.replay')?.setAttribute('aria-label', t('replay'));
}

export function setLang(lang) {
  state.lang = lang;
  document.documentElement.lang = lang;
  document.querySelectorAll('#lang-toggle button').forEach(b => b.setAttribute('aria-pressed', String(b.lang === lang)));
  applyStatic();
  document.dispatchEvent(new CustomEvent('langchange', { detail: { lang } }));
}

export function initLang() {
  document.querySelectorAll('#lang-toggle button').forEach(b => b.addEventListener('click', () => setLang(b.lang)));
  setLang(state.lang);
}
