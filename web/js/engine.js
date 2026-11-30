// The guide. Deterministic, no AI: it reads a lesson, points at the step's target and waits for the user's own tap.
// It never taps, types, drags or submits (spec rule 1). Forwarding a near-miss tap lives in forgive.js, nowhere else.
import { state, activeSection, go } from './router.js';
import { route } from './planner.js';
import { point, clear, setPaused } from './overlay.js';
import { describe, templateCaption } from './descriptors.js';
import { L, t, pickReassure } from './i18n.js';
import { speak, stopSpeaking } from './speech.js';
import { profile } from './store.js';

const frame = document.getElementById('phone-frame');
const $ = id => document.getElementById(id);
let graph = { edges: [] };
let g = null;   // { lesson, i, phase: 'guiding' | 'complete', paused, instr, spoken }
const timers = { reassure: 0, note: 0, noteHide: 0 };

export async function loadGraph() {
  graph = await (await fetch('/data/screen-graph.json')).json();
  return graph;
}
export const graphData = () => graph;
export const isGuiding = () => g?.phase === 'guiding';
export const guideTarget = () => (isGuiding() && !g.paused ? g.instr?.el ?? null : null);

// targets are looked up inside the active screen only; the home button is phone chrome, so it is looked up in the frame
const find = id => (id === 'nav-home' ? frame : activeSection()).querySelector(`[data-sh-id="${id}"]`);

// ---- caption ----
function caption({ step = '', text = '' } = {}) {
  const cap = $('guide-caption');
  cap.querySelector('.cap-step').textContent = step || ' ';
  const el = cap.querySelector('.cap-text');
  el.textContent = text;
  el.lang = state.lang;
}
function setChips(lessons = []) {
  $('cap-chips').replaceChildren(...lessons.map(lesson => {
    const b = Object.assign(document.createElement('button'), { type: 'button', textContent: L(lesson.title) });
    b.addEventListener('click', () => startLesson(lesson));
    return b;
  }));
}
function showReassure(text, ms = 3500) {
  const el = $('cap-reassure');
  el.textContent = text;
  el.lang = state.lang;
  el.hidden = false;
  clearTimeout(timers.reassure);
  timers.reassure = setTimeout(() => { el.hidden = true; }, ms);
}
function hideReassure() { clearTimeout(timers.reassure); $('cap-reassure').hidden = true; }

export function renderIdle() { hideReassure(); setChips(); caption({ text: t('idle') }); }

// A message that is not a lesson step (unmatched request, the PIN/OTP line). While a lesson runs it goes above the
// instruction and the instruction stays.
export function notify(text, lessons = []) {
  if (isGuiding()) { showReassure(text, 6000); speak(text); return; }
  setChips(lessons);
  caption({ text });
  speak(text);
}

// ---- planning: what should the user tap next, from the screen they are on? ----
function instruction() {
  const step = g.lesson.steps[g.i], cur = state.sid;
  if (cur === step.screen) {
    const el = find(step.target);
    if (el) {
      return { el, text: lang => step.caption?.[lang] || templateCaption(step.descriptor ?? describe(el), lang, el.dataset.shLabel) };
    }
    console.warn('guide: target missing', step.target, 'on', cur);
  }
  // Not on the step's screen: breadth-first search the screen graph and point at the first tap of the route.
  const edge = route(graph.edges, cur, step.screen)?.[0] ?? { via: 'nav-home' };
  const el = find(edge.via) ?? find('nav-home');
  const d = describe(el), label = el.dataset.shLabel;
  return { el, text: lang => templateCaption(d, lang, label) };
}

function show(reassure = false) {
  g.instr = instruction();
  point(g.instr.el);
  const text = g.instr.text(state.lang);
  setChips();
  caption({ step: t('step', { n: g.i + 1, total: g.lesson.steps.length }), text });
  const line = reassure ? pickReassure() : '';
  if (line) showReassure(line); else hideReassure();
  const key = `${g.i}|${g.instr.el.dataset.shId}|${state.sid}`;
  if (line || key !== g.spoken) {
    speak(line ? `${line} ${text}` : text);
    if (key !== g.spoken && profile.vibrateOnStep) navigator.vibrate?.(80);
    g.spoken = key;
  }
}

// Which step lives on the screen the user is on? The next one if they just did what was expected; otherwise the
// closest step on that screen (a recorded lesson may visit a screen twice).
function pickStep(sid) {
  const steps = g.lesson.steps;
  if (sid === steps[g.i].expectNext && steps[g.i + 1]?.screen === sid) return g.i + 1;
  let best = -1;
  steps.forEach((s, j) => { if (s.screen === sid && (best < 0 || Math.abs(j - g.i) < Math.abs(best - g.i))) best = j; });
  return best;
}

// The only way a step is done: the sandbox reports the screen became its expectNext.
function onScreen(sid) {
  if (!isGuiding()) return;
  const steps = g.lesson.steps, last = steps.length - 1, was = steps[g.i];
  if (g.i === last && sid === was.expectNext) return complete();
  const j = pickStep(sid);   // the screen belongs to a step: go to that step
  const onTrack = sid === was.expectNext;
  if (j >= 0) g.i = j;
  show(!onTrack && sid !== was.screen);               // anywhere else is a wrong screen: reassure, then re-plan
}

// A tap on the wrong element that changed nothing (a decoy): reassure and point again. Taps that change the screen
// are handled by onScreen. Blank space is not a mistake.
function onTap(e) {
  if (!isGuiding() || g.paused) return;
  const el = e.target.closest('[data-sh-id]');
  if (!el || e.target.closest('#shade, #completion-card')) return;
  const want = g.instr?.el;
  if (!want || el === want || want.contains(el) || el.contains(want)) return;
  const sid = state.sid;
  setTimeout(() => { if (isGuiding() && state.sid === sid) show(true); }, 350);
}

// ---- completion ----
function fillCard() {
  $('done-title').textContent = L(g.lesson.completion);
  $('done-sub').textContent = t('doneSub', { title: L(g.lesson.title) });
  $('btn-repeat').textContent = t('repeat');
  $('btn-close-card').textContent = t('close');
  caption({ text: L(g.lesson.completion) });
}
const lessonEvent = name => document.dispatchEvent(new CustomEvent(name));   // hands-free help opens and closes the mic with these

function complete() {
  g.phase = 'complete';
  lessonEvent('lesson:end');
  clear(); hideReassure(); setChips(); fillCard();
  $('completion-card').hidden = false;
  speak(L(g.lesson.completion));
  clearTimeout(timers.note);
  timers.note = setTimeout(familyNote, 900);
}
function familyNote() {
  if (g?.phase !== 'complete') return;
  const el = $('family-note');
  el.textContent = t('famNote', { title: L(g.lesson.title) });
  el.hidden = false;
  void el.offsetWidth;   // let the slide-in transition start from the hidden position
  el.classList.add('show');
  clearTimeout(timers.noteHide);
  timers.noteHide = setTimeout(() => { el.classList.remove('show'); setTimeout(() => { el.hidden = true; }, 450); }, 4500);
}
function hideCard() {
  clearTimeout(timers.note);
  $('completion-card').hidden = true;
  const el = $('family-note');
  el.classList.remove('show');
  el.hidden = true;
}

// ---- public controls ----
export function startLesson(lesson) {
  hideCard();
  g = { lesson, i: 0, phase: 'guiding', paused: false, spoken: '' };
  setPaused(false);
  show();
  lessonEvent('lesson:start');
}
export function stopLesson() { hideCard(); g = null; clear(); stopSpeaking(); renderIdle(); lessonEvent('lesson:end'); }
export function repeat() { if (isGuiding()) { g.spoken = ''; show(); } }
// "galti ho gayi": look at the screen the user is on, find where they are in the lesson, reassure and point again
export function recover() {
  if (!isGuiding()) return;
  const j = pickStep(state.sid);
  if (j >= 0) g.i = j;
  show(true);
}
// What the guide is saying and pointing at, for "what's this blue one?" (words only; the model never sees more)
export const stepInfo = () => ({ caption: g.instr.text(state.lang), descriptor: describe(g.instr.el) });
export function pause() { if (isGuiding()) { g.paused = true; setPaused(true); stopSpeaking(); } }
export function resume() { if (isGuiding()) { g.paused = false; setPaused(false); g.spoken = ''; show(); } }

// Called once from main.js, after forgive.js has registered its own tap listener (it must see a tap first).
export function initEngine() {
  document.addEventListener('screenchange', e => onScreen(e.detail.sid));
  document.addEventListener('langchange', () => {
    if (isGuiding()) { g.spoken = ''; show(); }
    else if (g?.phase === 'complete') fillCard();
    else renderIdle();
  });
  frame.addEventListener('click', onTap, true);
  $('btn-repeat').addEventListener('click', () => { const lesson = g.lesson; hideCard(); go('home'); startLesson(lesson); });
  $('btn-close-card').addEventListener('click', stopLesson);
  document.querySelector('#guide-caption .replay').addEventListener('click', () =>
    isGuiding() ? repeat() : speak($('guide-caption').querySelector('.cap-text').textContent));
  renderIdle();
}
