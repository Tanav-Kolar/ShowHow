import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { matchIntent } from '../web/js/intent.js';

const read = p => JSON.parse(readFileSync(new URL(`../web/${p}`, import.meta.url), 'utf8'));
const presets = read('lessons/index.json').map(id => read(`lessons/${id}.json`));
const family = (id, phrases) => ({ lessonId: id, source: 'recorded', triggers: phrases.map(text => ({ text, lang: 'hi-Latn' })) });

test('a family lesson that ties with a preset wins, so their own version is the one that plays', () => {
  const mine = family('recorded-pills', ['subah goli yaad dilana', 'dawai ka alarm']);
  const r = matchIntent('subah goli yaad dilane wala alarm', [...presets, mine]);
  assert.equal(r.lessonId, 'recorded-pills');
});

test('a family lesson for something different does not disturb the presets', () => {
  const mine = family('recorded-chai', ['chai ka timer']);
  assert.equal(matchIntent('send a photo', [...presets, mine]).lessonId, 'send-photo');
  assert.equal(matchIntent('chai ka timer', [...presets, mine]).lessonId, 'recorded-chai');
});

test('two family lessons that match equally are not guessed between', () => {
  const a = family('recorded-a', ['dawai ka alarm']), b = family('recorded-b', ['dawai ka alarm']);
  const r = matchIntent('dawai ka alarm', [a, b]);
  assert.equal(r.lessonId, null);
  assert.deepEqual(r.clarify.sort(), ['recorded-a', 'recorded-b']);
});
