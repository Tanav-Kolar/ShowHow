// UI strings, the reassurance lines and the language toggle. Lesson captions come from lesson data, not from here.
import { state } from './router.js';

export const STR = {
  banner: { en: 'Practice mode — this is a demo app, nothing is sent.', hi: 'अभ्यास मोड — यह डेमो ऐप है, कुछ भी भेजा नहीं जाता।' },
  idle: { en: 'What would you like to do on your phone?', hi: 'आप फ़ोन पर क्या करना चाहते हैं?' },
  placeholder: { en: 'Or type what you want to do', hi: 'या लिखिए कि क्या करना है' },
  go: { en: 'Go', hi: 'चलिए' },
  lessons: { en: 'Lessons', hi: 'पाठ' },
  lessonsBtn: { en: 'Lessons', hi: 'पाठ' },
  accessBtn: { en: 'Comfort', hi: 'सुविधा' },
  accessTitle: { en: 'Comfort & Accessibility', hi: 'सुविधा और सहजता' },
  teachBtn: { en: 'Teach Mode', hi: 'सिखाएं' },
  teachBack: { en: 'Back to Learn', hi: 'सीखने पर लौटें' },
  hfListening: { en: 'Listening for commands', hi: 'आदेश सुन रहा हूँ' },
  micRest: { en: 'Tap mic to ask for help', hi: 'मदद के लिए माइक दबाएं' },
  step: { en: 'Step {n} of {total}', hi: 'चरण {n} / {total}' },
  replay: { en: 'Say it again', hi: 'फिर से सुनाएं' },
  play: { en: 'Play', hi: 'चलाएं' },
  edit: { en: 'Edit', hi: 'बदलें' },
  listening: { en: 'Listening…', hi: 'सुन रहा हूँ…' },
  heard: { en: 'Heard: "{text}"', hi: 'सुना: "{text}"' },
  noVoice: { en: "Voice isn't available in this browser. Type what you want below.", hi: 'इस ब्राउज़र में आवाज़ नहीं चलती। नीचे लिखकर बताइए।' },
  noSpeech: { en: "I didn't hear anything. Try again, or type below.", hi: 'कुछ सुनाई नहीं दिया। फिर से बोलिए, या नीचे लिखिए।' },
  micBlocked: { en: 'The microphone is blocked. You can type instead.', hi: 'माइक बंद है। आप लिखकर भी बता सकते हैं।' },
  netVoice: { en: 'Voice needs the internet. Typing works without it.', hi: 'आवाज़ के लिए इंटरनेट चाहिए। लिखना बिना इंटरनेट के चलता है।' },
  teachOn: { en: 'Switch back to Learn mode first.', hi: 'पहले सीखने वाले मोड में वापस जाइए।' },
  preset: { en: 'Preset', hi: 'पहले से बना' },
  family: { en: 'Recorded by family', hi: 'परिवार ने रिकॉर्ड किया' },
  unmatched: { en: "I can't teach that yet. Pick one of these:", hi: 'यह अभी मैं नहीं सिखा सकता। इनमें से चुनिए:' },
  doneSub: { en: 'You finished: {title}', hi: 'आपने पूरा किया: {title}' },
  repeat: { en: 'Do it again', hi: 'फिर से करें' },
  close: { en: 'Done', hi: 'ठीक है' },
  stopped: { en: 'Okay, we will stop here.', hi: 'ठीक है, यहीं रोकते हैं।' },
  handsFreeHelp: { en: 'Hands-free help', hi: 'बिना हाथ लगाए मदद' },
  forgivingTaps: { en: 'Forgiving taps', hi: 'आसान टैप' },
  zoomToTarget: { en: 'Zoom to target', hi: 'निशाने पर ज़ूम' },
  largeCaptions: { en: 'Large captions', hi: 'बड़े अक्षर' },
  highContrast: { en: 'High contrast', hi: 'ज़्यादा कंट्रास्ट' },
  vibrateOnStep: { en: 'Vibrate on each step', hi: 'हर चरण पर कंपन' },
  speechPace: { en: 'Speaking speed', hi: 'बोलने की गति' },
  famNote: { en: 'Completed independently ✓ — {title}', hi: 'रमेश जी ने ख़ुद किया ✓ — {title}' },
  pinotp: {
    en: 'Showhow never asks for your PIN or OTP. Never share them with anyone.',
    hi: 'Showhow कभी PIN या OTP नहीं पूछता। इसे किसी को न बताएं।'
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
export const L = obj => obj?.[state.lang] ?? obj?.en ?? '';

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
