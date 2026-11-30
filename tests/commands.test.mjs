import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { commandOf, slowerPace, PHRASES } from '../web/js/commands.js';

test('every example in the spec table maps to its intent', () => {
  for (const [intent, phrases] of Object.entries(PHRASES)) for (const p of phrases) assert.equal(commandOf(`bhaiya ${p} please`), intent, p);
});

test('whole words only, and ordinary speech is not a command', () => {
  assert.equal(commandOf('my nextdoor neighbour'), null);
  assert.equal(commandOf('Stop!'), 'stop');
  assert.equal(commandOf('kitna paisa hai'), null);
  assert.equal(commandOf(''), null);
});

test('slower lowers the pace by 0.15 and stops at 0.6', () => {
  assert.equal(slowerPace(1), 0.85);
  assert.equal(slowerPace(0.7), 0.6);
  assert.equal(slowerPace(0.6), 0.6);
});

test('the browser table matches api/assist.py', () => {
  const py = readFileSync(new URL('../api/assist.py', import.meta.url), 'utf8');
  const block = py.slice(py.indexOf('PHRASES = {'), py.indexOf('}', py.indexOf('PHRASES = {')));
  const fromPy = Object.fromEntries([...block.matchAll(/"(\w+)": \[(.*?)\]/g)].map(m => [m[1], [...m[2].matchAll(/"(.*?)"/g)].map(x => x[1])]));
  assert.deepEqual(fromPy, PHRASES);
});
