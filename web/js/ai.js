// The browser's side of the AI layer. Every call returns null when AI is off or anything goes wrong, so the caller just
// carries on with its offline path. The key never reaches the browser: these only talk to this app's own /api routes.
import { state } from './router.js';

export async function checkHealth() {
  state.aiWhy = null;   // why AI is off: 'key' (server is up, no Sarvam key) or 'offline' (server unreachable)
  try {
    const r = await fetch('/api/health', { cache: 'no-store' });
    state.ai = r.ok && (await r.json()).ai === true;
    if (!state.ai) state.aiWhy = r.ok ? 'key' : 'offline';
  } catch {
    state.ai = false;
    state.aiWhy = 'offline';
  }
  const chip = document.getElementById('ai-status');
  chip.textContent = state.ai ? 'AI: on (Sarvam)' : state.aiWhy === 'key' ? 'AI: off (Sarvam key not set)' : 'AI: off (offline mode)';
  chip.classList.toggle('on', state.ai);
}

async function post(path, init) {
  if (!state.ai) return null;
  try {
    const r = await fetch(path, { method: 'POST', cache: 'no-store', ...init });
    return r.ok ? r : null;
  } catch {
    return null;
  }
}

async function json(path, body) {
  const r = await post(path, { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  if (!r) return null;
  try {
    const data = await r.json();
    return data.fallback ? null : data;   // the server marks a fallback; null tells the caller to use its own way
  } catch {
    return null;
  }
}

// Which lesson does this request mean? Resolves to { lessonId, confidence, clarify } or null.
export const apiIntent = (utterance, lessons) =>
  json('/api/intent', { utterance, lang: state.lang, lessons: lessons.map(l => ({ lessonId: l.lessonId, title: l.title, triggers: l.triggers })) });

// Captions, a title, trigger phrases and a completion line for a recorded lesson. Words only: the steps are not sent back.
export const apiCompose = (steps, appId) => json('/api/lesson/compose', { steps, appId, targetLangs: ['hi', 'en'] });

// What a spoken line means while a lesson runs: { intent, reply } or null. The caller reads those two fields only.
export const apiAssist = (utterance, caption, descriptor) => json('/api/assist', { utterance, caption, descriptor, lang: state.lang });

// A Sarvam voice for this line, as an audio Blob, or null.
export async function apiTts(text, pace) {
  const r = await post('/api/tts', {
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text, lang: state.lang === 'hi' ? 'hi-IN' : 'en-IN', pace })
  });
  if (!r || !(r.headers.get('content-type') ?? '').startsWith('audio/')) return null;
  return r.blob();
}

// What was said in this audio clip, or null.
export async function apiStt(blob, langHint = 'unknown') {
  const form = new FormData();
  form.append('audio', blob, 'clip.webm');
  form.append('langHint', langHint);
  const r = await post('/api/stt', { body: form });
  if (!r) return null;
  try {
    const data = await r.json();
    return data.fallback || !data.text ? null : data.text;
  } catch {
    return null;
  }
}
