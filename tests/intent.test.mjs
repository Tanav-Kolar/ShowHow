import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { matchIntent, normalise } from '../web/js/intent.js';

const read = p => JSON.parse(readFileSync(new URL(`../web/${p}`, import.meta.url), 'utf8'));
const lessons = read('lessons/index.json').map(id => read(`lessons/${id}.json`));

const cases = [
  ['send a photo', 'send-photo'],
  ['beti ko photo bhejni hai', 'send-photo'],
  ['बेटी को फ़ोटो भेजनी है', 'send-photo'],
  ['बेटी को फोटो भेजनी है', 'send-photo'],
  ['Priya ko tasveer bhejo', 'send-photo'],
  ['video call karna hai', 'video-call'],
  ['वीडियो कॉल करना है', 'video-call'],
  ['dawai ka alarm', 'medicine-reminder'],
  ['दवाई का अलार्म', 'medicine-reminder'],
  ['set medicine reminder', 'medicine-reminder'],
  ['subah goli yaad dilane wala alarm', 'medicine-reminder']   // worded differently from every trigger
];
for (const [text, want] of cases) {
  test(`"${text}" starts ${want}`, () => assert.equal(matchIntent(text, lessons).lessonId, want));
}

test('an unrelated request is unmatched and suggests two lessons', () => {
  const r = matchIntent('order pizza', lessons);
  assert.equal(r.lessonId, null);
  assert.equal(r.clarify.length, 2);
});

test('the nukta spelling and the plain spelling normalise the same', () => {
  assert.deepEqual(normalise('फ़ोटो'), normalise('फोटो'));
});

test('every preset has at least 8 triggers covering hi, hi-Latn and en', () => {
  for (const l of lessons) {
    assert.ok(l.triggers.length >= 8, l.lessonId);
    for (const lang of ['hi', 'hi-Latn', 'en']) assert.ok(l.triggers.some(t => t.lang === lang), `${l.lessonId} ${lang}`);
  }
});
