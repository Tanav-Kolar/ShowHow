// Teach mode: a family member does a task in the practice phone while talking. This records the taps and the narration,
// turns them into a lesson (compose.js, with Sarvam polishing the words when AI is on), and lets them review, edit and save.
import { state, go } from './router.js';
import { describe } from './descriptors.js';
import { buildLesson, scrub, SENSITIVE } from './compose.js';
import { stopLesson, startLesson, graphData } from './engine.js';
import { listen, canListen } from './recognize.js';
import { canRecord, startClip, closeMic } from './audio.js';
import { apiStt, apiCompose } from './ai.js';
import { loadRecorded, saveRecorded } from './store.js';
import { presets } from './lessons.js';
import { validate } from './validate.js';
import { setIsland } from './phone.js';
import { t } from './i18n.js';

const $ = id => document.getElementById(id);
const frame = $('phone-frame');
let rec = null;     // while recording: { t0, seq, events, chunks, pending, lastSid, stop, clip, jobs }
let draft = null;   // the lesson being reviewed
let exportUrl = '';

const NOTICE = {
  unsupported: 'This browser cannot listen, so only your taps are recorded.',
  'not-allowed': 'The microphone is blocked. Your taps are still recorded.',
  network: 'Voice needs the internet. Your taps are still recorded.'
};
const status = text => { $('teach-status').textContent = text; };
const say = text => { const p = $('review-msg'); if (p) p.textContent = text; };

function make(tag, props = {}, ...kids) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...kids);
  return node;
}

// ---- mode ----
function setTeaching(on) {
  if (on === state.teaching) return;
  if (!on && rec) finish();
  state.teaching = on;
  frame.classList.toggle('teaching', on);
  $('teach-badge').hidden = !on;
  $('teach-tools').hidden = !on;
  const toggle = $('teach-toggle');
  toggle.setAttribute('aria-pressed', String(on));
  toggle.textContent = on ? t('teachBack') : t('teachBtn');
  if (on) { stopLesson(); go('home'); status('Press Record, then do the task on the phone while you talk.'); }
}

// ---- recording ----
// What was said since the last tap. (Browser listening feeds this; with Sarvam each step's clip is transcribed instead.)
export function narrate(text) { if (rec) rec.pending = `${rec.pending} ${text}`.trim(); }

const add = ev => rec.events.push({ seq: ++rec.seq, t: Math.round(performance.now() - rec.t0), ...ev });
const flush = (r, beforeSeq) => { if (r.pending) { r.chunks.push({ beforeSeq, text: r.pending }); r.pending = ''; } };
const taps = () => rec.events.filter(e => e.type === 'tap').length;

function startRecording() {
  go('home');                     // every lesson starts on the home screen
  $('lesson-review').hidden = true;
  draft = null;
  const r = rec = { t0: performance.now(), seq: 0, events: [], chunks: [], pending: '', lastSid: state.sid, stop: null, clip: null, jobs: [] };
  $('record-button').textContent = 'Stop';
  $('record-button').classList.add('on');
  setIsland('recording', 'Rec · 0 taps');
  status('Recording… do the task and say what you are doing. Taps so far: 0');
  const browserNarration = () => {
    r.stop = listen({ onText: narrate, onProblem: p => status(NOTICE[p] ?? NOTICE.unsupported) });
  };
  if (state.ai && canRecord) {    // Sarvam hears the narration: one clip per step, each a complete audio file
    startClip().then(clip => { if (rec === r) r.clip = clip; else clip.stop(); }).catch(() => { status(NOTICE['not-allowed']); });
  } else {
    browserNarration();
    if (!canListen) status(NOTICE.unsupported);
  }
}

// Cut the clip at a tap: the next clip is already running before the old one is stopped, so no speech is lost.
async function cut(r, beforeSeq) {
  const old = r.clip;
  r.clip = null;
  try { r.clip = await startClip(); } catch { r.clip = null; }
  r.jobs.push(old.stop().then(blob => transcribe(r, blob, beforeSeq)));
}

async function transcribe(r, blob, beforeSeq) {
  if (blob.size < 1500) return;   // silence, or a click
  const text = await apiStt(blob, state.lang === 'hi' ? 'hi-IN' : 'en-IN');
  if (text) r.chunks.push({ beforeSeq, text });
}

function onTap(e) {   // capture phase, so state.sid is still the screen the tap happened on
  if (!rec || !e.isTrusted) return;
  const el = e.target.closest('[data-sh-id]');
  if (!el || e.target.closest('#shade, #completion-card')) return;
  const f = frame.getBoundingClientRect(), r = el.getBoundingClientRect();
  const seq = rec.seq + 1;
  flush(rec, seq);                // what was said before this tap belongs to its step
  if (rec.clip) cut(rec, seq);
  add({ type: 'tap', screen: state.sid, target: el.dataset.shId, label: el.dataset.shLabel ?? '',
    rect: [r.left - f.left, r.top - f.top, r.width, r.height].map(Math.round), descriptor: describe(el) });
  setIsland('recording', `Rec · ${taps()} taps`);
  status(`Recording… taps so far: ${taps()}`);
}

function onScreen(e) {
  if (!rec || e.detail.sid === rec.lastSid) return;
  rec.lastSid = e.detail.sid;
  add({ type: 'screen', screen: e.detail.sid });
}

async function finish() {
  const r = rec;
  rec = null;
  r.stop?.();
  $('record-button').textContent = 'Record';
  $('record-button').classList.remove('on');
  setIsland('idle');
  if (r.clip) { const last = r.clip; r.clip = null; r.jobs.push(last.stop().then(blob => transcribe(r, blob, null))); }
  else flush(r, null);            // speech after the last tap goes to the completion notes
  if (r.jobs.length) { status('Listening to what you said…'); await Promise.allSettled(r.jobs); }
  closeMic();

  const recording = { schema: 'showhow.recording/1', appStart: 'home', events: r.events, narrationChunks: r.chunks };
  const lesson = buildLesson(recording);
  if (!lesson.steps.length) { status('Nothing to save yet: tap through a task on the phone first.'); return; }
  if (state.ai) { status('Writing the captions…'); await polish(lesson); }
  const noKey = state.aiWhy === 'key' ? ' AI captions: Sarvam key not set, so these are plain captions.' : '';   // the one feature here that needs a key
  status(`Recorded ${lesson.steps.length} steps. Check the captions below, then save.${noKey}`);
  open(lesson);
}

// Sarvam only ever supplies words: captions, a title, phrases and a completion line. The screens and targets stay as recorded.
async function polish(lesson) {
  const steps = lesson.steps.map((s, i) => ({
    index: i + 1, label: s.label, descriptor: s.descriptor, template: { hi: s.caption.hi, en: s.caption.en },
    narration: SENSITIVE.test(s.narration.raw) ? '' : s.narration.raw   // private-sounding speech is never sent
  }));
  const out = await apiCompose(steps, lesson.appId);
  if (!out) return;               // offline or failed: the template captions stand
  out.steps.forEach(item => {
    const step = lesson.steps[item.index - 1];
    if (!step || item.source !== 'ai') return;
    step.caption = { hi: item.caption.hi, en: item.caption.en };
    step.narration.clean = { hi: item.caption.hi, en: item.caption.en };
    step.captionSource = 'ai';
  });
  lesson.title = out.title;
  lesson.triggers = out.triggers;
  lesson.completion = out.completion;
}

// ---- review ----
const pretty = sid => sid.replace('.', ' › ').replaceAll('-', ' ');
const langOf = text => (/[ऀ-ॿ]/.test(text) ? 'hi' : 'en');

function open(lesson) {
  draft = lesson;
  render();
  $('lesson-review').hidden = false;
}

function field(label, value, onInput, lang) {
  const input = make('input', { type: 'text', className: 'rv-in', value, lang });
  input.setAttribute('aria-label', label);
  input.addEventListener('input', () => onInput(input.value));
  return make('label', { className: 'rv-field' }, make('span', { textContent: label }), input);
}

function render() {
  const root = $('lesson-review');
  root.replaceChildren(make('h3', { textContent: 'Review your lesson' }));

  root.append(
    field('Name (English)', draft.title.en, v => { draft.title.en = v; }, 'en'),
    field('Name (हिन्दी)', draft.title.hi, v => { draft.title.hi = v; }, 'hi')
  );

  const list = make('ol', { className: 'rv-steps' });
  draft.steps.forEach((step, i) => {
    const raw = step.narration?.raw ?? '';
    const ai = step.captionSource === 'ai' ? ' · written with AI' : '';
    const li = make('li', { className: 'rv-step' },
      make('p', { className: 'rv-where', textContent: `Step ${i + 1} · ${pretty(step.screen)} · tap ${step.label || step.target}${ai}` }),
      make('p', { className: 'rv-raw', textContent: raw || '(no narration)' }));
    if (SENSITIVE.test(raw)) {
      li.append(make('p', { className: 'rv-warn', textContent: 'This may contain a PIN, OTP, password or number. It will not be saved.' }));
    }
    li.append(
      field('Caption (English)', step.caption.en, v => { step.caption.en = v; step.captionSource = 'edited'; }, 'en'),
      field('Caption (हिन्दी)', step.caption.hi, v => { step.caption.hi = v; step.captionSource = 'edited'; }, 'hi')
    );
    list.append(li);
  });
  root.append(list);

  if (SENSITIVE.test(draft.completionNotes ?? '')) {
    root.append(make('p', { className: 'rv-warn', textContent: 'What you said at the end may contain private details. It will not be saved.' }));
  }

  // trigger phrases: what a person might say to ask for this lesson
  const chips = make('div', { className: 'tchips' });
  draft.triggers.forEach((t, i) => {
    const remove = make('button', { type: 'button', textContent: '×' });
    remove.setAttribute('aria-label', `Remove ${t.text}`);
    remove.addEventListener('click', () => { draft.triggers.splice(i, 1); render(); });
    chips.append(make('span', { className: 'tchip' }, `${t.text} (${t.lang})`, remove));
  });
  const phrase = make('input', { type: 'text', className: 'rv-in', placeholder: 'e.g. subah goli yaad dilana' });
  phrase.setAttribute('aria-label', 'New phrase');
  const lang = make('select', { className: 'rv-in' },
    make('option', { value: 'hi-Latn', textContent: 'Hindi, English letters' }), make('option', { value: 'hi', textContent: 'हिन्दी' }), make('option', { value: 'en', textContent: 'English' }));
  lang.setAttribute('aria-label', 'Language of the phrase');
  const addBtn = make('button', { type: 'button', className: 'tbtn', textContent: 'Add phrase' });
  addBtn.addEventListener('click', () => {
    const text = phrase.value.trim();
    if (!text) return;
    draft.triggers.push({ text, lang: langOf(text) === 'hi' ? 'hi' : lang.value });
    render();
  });
  root.append(make('h4', { textContent: 'What people might say' }), chips, make('div', { className: 'rv-add' }, phrase, lang, addBtn));

  // actions. Export is a real link, so no program ever clicks for the user.
  const tryBtn = make('button', { type: 'button', className: 'tbtn', textContent: 'Try it' });
  tryBtn.addEventListener('click', () => { const lesson = scrub(draft); setTeaching(false); startLesson(lesson); });
  const saveBtn = make('button', { type: 'button', className: 'tbtn primary', textContent: 'Save' });
  saveBtn.addEventListener('click', save);
  const exp = make('a', { className: 'tbtn', textContent: 'Export JSON', download: 'lesson.json', href: '#' });
  exp.addEventListener('click', () => {
    URL.revokeObjectURL(exportUrl);
    const lesson = scrub(draft);
    exportUrl = URL.createObjectURL(new Blob([JSON.stringify(lesson, null, 2)], { type: 'application/json' }));
    exp.href = exportUrl;
    exp.download = `${lesson.lessonId}.json`;
  });
  const file = make('input', { type: 'file', accept: 'application/json,.json' });
  file.addEventListener('change', () => { if (file.files[0]) importFile(file.files[0]); });
  const imp = make('label', { className: 'tbtn' }, 'Import JSON', file);
  root.append(make('div', { className: 'rv-actions' }, tryBtn, saveBtn, exp, imp), make('p', { id: 'review-msg', role: 'status' }));
}

function save() {
  const lesson = scrub(draft);
  if (!lesson.title.en.trim() && !lesson.title.hi.trim()) { say('Give the lesson a name first.'); return; }
  if (!lesson.triggers.length) {   // with no phrases nobody could ask for it, so the name becomes the phrase
    for (const lang of ['en', 'hi']) if (lesson.title[lang].trim()) lesson.triggers.push({ text: lesson.title[lang].trim(), lang });
  }
  const all = loadRecorded().filter(l => l.lessonId !== lesson.lessonId);
  all.push(lesson);
  if (!saveRecorded(all)) { say('Could not save: this browser is blocking storage.'); return; }
  draft = structuredClone(lesson);
  document.dispatchEvent(new CustomEvent('lessons:changed'));
  say('Saved. It is now in the lesson list.');
}

// ---- import ----
function check(lesson) {
  if (lesson?.schema !== 'showhow.lesson/2') return 'That file is not a Showhow lesson.';
  if (typeof lesson.lessonId !== 'string' || !lesson.title || !Array.isArray(lesson.steps) || !lesson.steps.length) return 'That lesson has no steps.';
  for (const s of lesson.steps) {
    if (![s.screen, s.target, s.expectNext].every(v => typeof v === 'string') || !s.caption) return 'One of its steps is incomplete.';
  }
  const problems = validate(graphData(), [lesson]);
  return problems.length ? `That lesson does not match this phone: ${problems[0]}` : '';
}

async function importFile(file) {
  let lesson;
  try { lesson = JSON.parse(await file.text()); } catch { say('That file is not valid JSON.'); return; }
  const problem = check(lesson);
  if (problem) { say(problem); return; }
  lesson.source = 'recorded';
  lesson.triggers ??= [];
  if (presets.some(p => p.lessonId === lesson.lessonId)) lesson.lessonId = `recorded-${Date.now().toString(36)}`;   // never shadow a preset
  open(lesson);
  say('Imported. Check it, then save.');
}

export function initTeach() {
  $('teach-toggle').addEventListener('click', () => setTeaching(!state.teaching));
  $('record-button').addEventListener('click', () => (rec ? finish() : startRecording()));
  frame.addEventListener('click', onTap, true);
  document.addEventListener('screenchange', onScreen);
  document.addEventListener('lesson:edit', e => { setTeaching(true); open(structuredClone(e.detail)); });
}
