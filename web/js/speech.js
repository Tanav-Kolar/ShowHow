// Speech output. With AI on the voice is Sarvam's; otherwise, or if that fails, it is the browser's own voice.
// Speech is never the only channel: every spoken line is also written in the caption.
import { state } from './router.js';
import { profile } from './store.js';
import { apiTts } from './ai.js';

const ok = 'speechSynthesis' in window;
let voices = [];
if (ok) {
  const load = () => { voices = speechSynthesis.getVoices(); };
  load();
  speechSynthesis.addEventListener('voiceschanged', load);
}

const tagOf = v => v.lang.replace('_', '-');
const pick = prefix => voices.find(v => tagOf(v).startsWith(prefix) && v.localService) ?? voices.find(v => tagOf(v).startsWith(prefix));

let turn = 0, audio = null;
const cache = new Map();   // the same line is only ever fetched once: replays and repeated steps cost nothing

function stopAudio() { if (audio) { audio.pause(); audio = null; } }

async function playSarvam(text, mine) {
  const key = `${state.lang}|${profile.speechPace}|${text}`;
  let url = cache.get(key);
  if (!url) {
    const blob = await apiTts(text, 0.9 * profile.speechPace);
    if (!blob) return false;
    url = URL.createObjectURL(blob);
    cache.set(key, url);
    if (cache.size > 40) { const [oldKey, oldUrl] = cache.entries().next().value; URL.revokeObjectURL(oldUrl); cache.delete(oldKey); }
  }
  if (mine !== turn) return true;            // a newer line has already started: this one is out of date, say nothing
  return new Promise(resolve => {
    stopAudio();
    audio = new Audio(url);
    audio.onended = () => resolve(true);
    audio.onerror = () => resolve(false);
    audio.play().catch(() => resolve(false));
  });
}

function playBrowser(text) {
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

// Resolves when the line has been spoken (or straight away if nothing can speak it).
// Hands-free help listens to the 'speaking' event, so the guide never hears its own voice.
const announce = on => document.dispatchEvent(new CustomEvent('speaking', { detail: { on } }));

export async function speak(text) {
  if (!text) return;
  const mine = ++turn;
  stopAudio();
  if (ok) speechSynthesis.cancel();
  announce(true);
  try {
    if (state.ai && (await playSarvam(text, mine))) return;
    if (mine === turn) await playBrowser(text);
  } finally {
    if (mine === turn) announce(false);   // a newer line owns the event now if it is not ours
  }
}

export function stopSpeaking() {
  turn++;
  stopAudio();
  if (ok) speechSynthesis.cancel();
  announce(false);
}
