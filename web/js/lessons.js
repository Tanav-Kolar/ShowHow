// Lesson loading, the lesson list, and the typed-request path (the same path a spoken request will use).
import { state } from './router.js';
import { matchIntent } from './intent.js';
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

// Returns what happened: 'empty' | 'fixed' (the PIN/OTP line) | 'started' | 'unmatched'.
// Typed text is checked here in the browser, so a PIN or OTP never leaves the device.
export function submitIntent(raw) {
  const text = raw.trim();
  if (!text) return 'empty';
  if (PIN.test(text) || PIN_HI.test(text)) { notify(t('pinotp')); return 'fixed'; }
  if (state.teaching) { notify(t('teachOn')); return 'teaching'; }
  const lessons = allLessons(), r = matchIntent(text, lessons);
  if (r.lessonId) { startLesson(lessons.find(l => l.lessonId === r.lessonId)); return 'started'; }
  notify(t('unmatched'), lessons);
  return 'unmatched';
}

export function initIntent() {
  $('intent-form').addEventListener('submit', e => {
    e.preventDefault();
    const input = $('text-intent-input');
    const result = submitIntent(input.value);
    if (result === 'started' || result === 'fixed') input.value = '';   // stays filled after no match so it can be fixed
  });
  document.addEventListener('langchange', renderList);
  document.addEventListener('lessons:changed', renderList);   // Teach mode saved or changed a lesson
}
