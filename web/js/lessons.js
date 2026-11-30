// Lesson loading, the lesson list, and the typed-request path (the same path a spoken request will use).
import { state } from './router.js';
import { matchIntent } from './intent.js';
import { apiIntent } from './ai.js';
import { startLesson, notify } from './engine.js';
import { L, t } from './i18n.js';
import { loadRecorded } from './store.js';

const $ = id => document.getElementById(id);
export let presets = [];
export const allLessons = () => [...presets, ...loadRecorded()];

export async function loadPresets() {
  const ids = await (await fetch('/lessons/index.json')).json();
  presets = await Promise.all(ids.map(async id => (await fetch(`/lessons/${id}.json`)).json()));
}

export function renderList() {
  $('lesson-list').replaceChildren(...allLessons().map(lesson => {
    const li = document.createElement('li');
    const name = Object.assign(document.createElement('span'), { className: 'lt' });
    name.append(L(lesson.title), Object.assign(document.createElement('span'), {
      className: 'badge', textContent: t(lesson.source === 'recorded' ? 'family' : 'preset')
    }));
    const play = Object.assign(document.createElement('button'), { type: 'button', className: 'play', textContent: t('play') });
    play.setAttribute('aria-label', `${t('play')}: ${L(lesson.title)}`);
    play.addEventListener('click', () => (state.teaching ? notify(t('teachOn')) : startLesson(lesson)));
    li.append(name, play);
    if (lesson.source === 'recorded') {   // family-made lessons can be opened again in Teach mode
      const edit = Object.assign(document.createElement('button'), { type: 'button', className: 'play quiet', textContent: t('edit') });
      edit.setAttribute('aria-label', `${t('edit')}: ${L(lesson.title)}`);
      edit.addEventListener('click', () => document.dispatchEvent(new CustomEvent('lesson:edit', { detail: lesson })));
      li.append(edit);
    }
    return li;
  }));
}

const PIN = /\b(pin|otp|password)\b/i, PIN_HI = /पिन|ओटीपी|पासवर्ड/;

// A request that mentions a PIN, OTP or password gets the fixed line and goes no further (never to a model).
export function pinGuard(text) {
  if (!PIN.test(text) && !PIN_HI.test(text)) return false;
  notify(t('pinotp'));
  return true;
}

// Resolves to what happened: 'empty' | 'fixed' (the PIN/OTP line) | 'teaching' | 'started' | 'unmatched'.
// The PIN/OTP check runs here in the browser first, so a request about one never leaves the device.
// With AI on, Sarvam reads the request; if it is off, fails, or finds nothing, the offline matcher gets its turn.
export async function submitIntent(raw) {
  const text = raw.trim();
  if (!text) return 'empty';
  if (pinGuard(text)) return 'fixed';
  if (state.teaching) { notify(t('teachOn')); return 'teaching'; }
  const lessons = allLessons();
  const ai = state.ai ? await apiIntent(text, lessons) : null;
  const chosen = lessons.find(l => l.lessonId === ai?.lessonId)                 // only an id we sent can be chosen
    ?? lessons.find(l => l.lessonId === matchIntent(text, lessons).lessonId);   // otherwise the offline matcher
  if (chosen) { startLesson(chosen); return 'started'; }
  notify(ai?.clarify ? L(ai.clarify) : t('unmatched'), lessons);
  return 'unmatched';
}

export function initIntent() {
  $('intent-form').addEventListener('submit', async e => {
    e.preventDefault();
    const input = $('text-intent-input');
    const result = await submitIntent(input.value);
    if (result === 'started' || result === 'fixed') input.value = '';   // stays filled after no match so it can be fixed
  });
  document.addEventListener('langchange', renderList);
  document.addEventListener('lessons:changed', renderList);   // Teach mode saved or changed a lesson
}
