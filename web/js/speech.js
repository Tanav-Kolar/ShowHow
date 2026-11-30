// Speech output. Browser voices for now; a Sarvam voice replaces this path when the API is on (stage 4).
// Speech is never the only channel: every spoken line is also written in the caption.
import { state } from './router.js';
import { profile } from './store.js';

const ok = 'speechSynthesis' in window;
let voices = [];
if (ok) {
  const load = () => { voices = speechSynthesis.getVoices(); };
  load();
  speechSynthesis.addEventListener('voiceschanged', load);
}

const tagOf = v => v.lang.replace('_', '-');
const pick = prefix => voices.find(v => tagOf(v).startsWith(prefix) && v.localService) ?? voices.find(v => tagOf(v).startsWith(prefix));

// Resolves when the line has been spoken (or straight away if there is no voice).
export function speak(text) {
  return new Promise(resolve => {
    if (!ok || !text) return resolve();
    speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(text);
    u.lang = state.lang === 'hi' ? 'hi-IN' : 'en-IN';
    u.rate = 0.9 * profile.speechPace;
    const v = state.lang === 'hi' ? pick('hi') : pick('en-IN') ?? pick('en');
    if (v) u.voice = v;
    u.onend = u.onerror = () => resolve();
    speechSynthesis.speak(u);
  });
}

export function stopSpeaking() { if (ok) speechSynthesis.cancel(); }
