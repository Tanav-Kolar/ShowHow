import test from 'node:test';
import assert from 'node:assert/strict';
import { buildLesson, scrub, SENSITIVE, isoLocal } from '../web/js/compose.js';

const d = (region, colour, icon = '') => ({ region, colour, icon });
const tap = (seq, screen, target, label, descriptor) => ({ seq, t: seq * 100, type: 'tap', screen, target, label, rect: [0, 0, 50, 50], descriptor });
const screen = (seq, name) => ({ seq, t: seq * 100, type: 'screen', screen: name });

// The medicine-reminder task done by hand, with one tap on a decoy icon that did nothing.
const recording = {
  schema: 'showhow.recording/1', appStart: 'home',
  events: [
    tap(1, 'home', 'app-camera', 'Camera', d('top', 'grey', 'camera')),
    tap(2, 'home', 'app-clock', 'Clock', d('top-right', 'orange', 'clock')), screen(3, 'clock.alarms'),
    tap(4, 'clock.alarms', 'btn-add-alarm', 'Add alarm', d('bottom-right', 'orange', 'plus')), screen(5, 'clock.pick-time'),
    tap(6, 'clock.pick-time', 'time-0800', '8:00 AM', d('top-left', 'white')), screen(7, 'clock.pick-repeat'),
    tap(8, 'clock.pick-repeat', 'repeat-daily', 'Roz', d('top', 'white')), screen(9, 'clock.pick-label'),
    tap(10, 'clock.pick-label', 'label-dawai', 'Dawai', d('top-left', 'white')), screen(11, 'clock.review'),
    tap(12, 'clock.review', 'btn-save-alarm', 'Save', d('bottom', 'orange', 'check')), screen(13, 'clock.alarms-saved')
  ],
  narrationChunks: [
    { beforeSeq: 2, text: 'pehle ye orange clock dabao' },
    { beforeSeq: 6, text: 'phir subah aath baje' },
    { beforeSeq: 12, text: 'my pin is 1234' },
    { beforeSeq: null, text: 'bas ho gaya' }
  ]
};
const lesson = buildLesson(recording, new Date(2026, 10, 30, 12, 0, 0));

test('a tap that did not change the screen is dropped; the other six become steps', () => {
  assert.equal(lesson.steps.length, 6);
  assert.deepEqual(lesson.steps.map(s => s.target), ['app-clock', 'btn-add-alarm', 'time-0800', 'repeat-daily', 'label-dawai', 'btn-save-alarm']);
});

test('each step expects the screen the recording showed next, so the steps chain', () => {
  lesson.steps.slice(0, -1).forEach((s, i) => assert.equal(s.expectNext, lesson.steps[i + 1].screen));
  assert.equal(lesson.steps.at(-1).expectNext, 'clock.alarms-saved');
  assert.equal(lesson.startScreen, 'home');
  assert.equal(lesson.appId, 'clock');
});

test('narration said before a tap belongs to that step; speech after the last tap goes to the notes', () => {
  assert.equal(lesson.steps[0].narration.raw, 'pehle ye orange clock dabao');
  assert.equal(lesson.steps[1].narration.raw, '');
  assert.equal(lesson.steps[2].narration.raw, 'phir subah aath baje');
  assert.equal(lesson.completionNotes, 'bas ho gaya');
});

test('captions come from the recorded descriptor in both languages and are marked as templates', () => {
  assert.equal(lesson.steps[0].caption.en, 'Top right, tap the orange clock');
  assert.equal(lesson.steps[0].caption.hi, 'ऊपर दाईं तरफ़, नारंगी घड़ी पर दबाइए');
  assert.ok(lesson.steps.every(s => s.captionSource === 'template'));
});

test('the draft follows the lesson schema', () => {
  assert.equal(lesson.schema, 'showhow.lesson/2');
  assert.equal(lesson.source, 'recorded');
  assert.match(lesson.lessonId, /^recorded-/);
  assert.match(lesson.createdAt, /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d[+-]\d\d:\d\d$/);
  assert.match(isoLocal(new Date(2026, 10, 30, 12, 0, 0)), /^2026-11-30T12:00:00[+-]\d\d:\d\d$/);
});

test('a PIN in the narration is flagged and scrubbed from what gets saved, while the draft keeps it for review', () => {
  assert.equal(lesson.flags.sensitiveContentDetected, true);
  const saved = scrub(lesson);
  assert.equal(saved.steps[5].narration.raw, '');
  assert.equal(saved.steps[0].narration.raw, 'pehle ye orange clock dabao');
  assert.equal(lesson.steps[5].narration.raw, 'my pin is 1234');
});

test('sensitive wording is caught in English and Hindi, ordinary narration is not', () => {
  for (const text of ['my OTP is five', 'aadhaar number', 'the password', 'it is 1234', 'पिन बताओ', 'ओटीपी आया']) assert.ok(SENSITIVE.test(text), text);
  for (const text of ['tap the orange clock', 'at 8 o clock', 'phir subah aath baje', 'press 123']) assert.ok(!SENSITIVE.test(text), text);
});

test('a recording where nothing changed screen produces no steps', () => {
  const none = buildLesson({ appStart: 'home', events: [tap(1, 'home', 'app-camera', 'Camera', d('top', 'grey', 'camera'))], narrationChunks: [] });
  assert.equal(none.steps.length, 0);
});
