// Lesson loading, the lesson list, AI intent analysis feedback, and the typed-request path.
import { state } from './router.js';
import { matchIntent } from './intent.js';
import { apiIntent } from './ai.js';
import { startLesson, notify } from './engine.js';
import { L, t } from './i18n.js';
import { loadRecorded } from './store.js';
import { setIsland } from './phone.js';

const $ = id => document.getElementById(id);
export let presets = [];
export const allLessons = () => [...presets, ...loadRecorded()];

export function setAiPill(mode, text) {
  const pill = $('ai-intent-pill'), span = $('ai-intent-text');
  if (!pill || !span) return;
  pill.className = `ai-intent-pill ${mode}`.trim();
  span.textContent = text;
  pill.hidden = !text;
}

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
    play.addEventListener('click', () => {
      $('lessons-dialog')?.close();
      if (state.teaching) notify(t('teachOn'));
      else startLesson(lesson);
    });
    li.append(name, play);
    if (lesson.source === 'recorded') {
      const edit = Object.assign(document.createElement('button'), { type: 'button', className: 'play quiet', textContent: t('edit') });
      edit.setAttribute('aria-label', `${t('edit')}: ${L(lesson.title)}`);
      edit.addEventListener('click', () => {
        $('lessons-dialog')?.close();
        document.dispatchEvent(new CustomEvent('lesson:edit', { detail: lesson }));
      });
      li.append(edit);
    }
    return li;
  }));
}

const PIN = /\b(pin|otp|password)\b/i, PIN_HI = /पिन|ओटीपी|पासवर्ड/;

export function pinGuard(text) {
  if (!PIN.test(text) && !PIN_HI.test(text)) return false;
  setAiPill('matched', state.lang === 'hi' ? 'सुरक्षा नियम: PIN/OTP कभी नहीं पूछा जाता' : 'Safety rule: Showhow never asks for PIN or OTP');
  notify(t('pinotp'));
  return true;
}

export async function submitIntent(raw) {
  const text = raw.trim();
  if (!text) return 'empty';
  if (pinGuard(text)) return 'fixed';
  if (state.teaching) { notify(t('teachOn')); return 'teaching'; }

  const lessons = allLessons();
  setIsland('analyzing', state.lang === 'hi' ? 'AI समझ रहा है…' : 'AI analyzing…');
  setAiPill('analyzing', state.lang === 'hi' ? `AI इच्छा समझ रहा है: "${text}"…` : `AI analyzing wish: "${text}"…`);

  const ai = state.ai ? await apiIntent(text, lessons) : null;
  const offline = matchIntent(text, lessons);
  const chosen = lessons.find(l => l.lessonId === ai?.lessonId)
    ?? lessons.find(l => l.lessonId === offline.lessonId);

  setIsland('idle');
  if (chosen) {
    const conf = ai?.lessonId ? Math.round((ai.confidence ?? 0.9) * 100) : Math.round((offline.score ?? 0.85) * 100);
    setAiPill('matched', state.lang === 'hi'
      ? `AI ने समझा: "${L(chosen.title)}" (${conf}% मिलान)`
      : `AI intent: "${L(chosen.title)}" (${conf}% match)`);
    startLesson(chosen);
    return 'started';
  }

  setAiPill('analyzing', state.lang === 'hi' ? `सुना: "${text}" — नीचे से चुनें` : `Heard: "${text}" — pick a lesson below`);
  notify(ai?.clarify ? L(ai.clarify) : t('unmatched'), lessons);
  return 'unmatched';
}

export function initIntent() {
  $('intent-form').addEventListener('submit', async e => {
    e.preventDefault();
    const input = $('text-intent-input');
    const result = await submitIntent(input.value);
    if (result === 'started' || result === 'fixed') input.value = '';
  });
  document.addEventListener('langchange', renderList);
  document.addEventListener('lessons:changed', renderList);
}
