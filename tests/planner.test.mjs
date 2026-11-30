import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { route } from '../web/js/planner.js';

const { edges } = JSON.parse(readFileSync(new URL('../web/data/screen-graph.json', import.meta.url), 'utf8'));
const vias = path => path.map(e => e.via);

test('home to Priya\'s chat is two taps', () => {
  assert.deepEqual(vias(route(edges, 'home', 'connect.chat')), ['app-connect', 'contact-priya']);
});

test('a wrong contact is undone with its back arrow, the shortest way', () => {
  assert.deepEqual(vias(route(edges, 'connect.chat-other', 'connect.chat-list')), ['btn-back']);
});

test('a wrong screen deep in Connect routes to the Clock through the home button', () => {
  assert.deepEqual(vias(route(edges, 'connect.gallery', 'clock.alarms')), ['nav-home', 'app-clock']);
});

test('the home button is the way out of the call screen', () => {
  assert.deepEqual(vias(route(edges, 'connect.calling', 'home')), ['nav-home']);
});

test('already there needs no route', () => {
  assert.deepEqual(route(edges, 'home', 'home'), []);
});

test('an unknown screen has no route', () => {
  assert.equal(route(edges, 'home', 'nowhere'), null);
});

test('every screen in the graph can be reached from home and can get back to it', () => {
  const TIMED = new Set(['connect.in-call']);   // the call screen moves on by itself after 3 s, so no tap leads there
  const nodes = new Set(edges.flatMap(e => [e.from, e.to]).filter(n => n !== '*'));
  for (const n of nodes) {
    if (!TIMED.has(n)) assert.ok(route(edges, 'home', n), `home -> ${n}`);
    assert.ok(route(edges, n, 'home'), `${n} -> home`);
  }
});

test('every lesson step is reachable from the lesson start', () => {
  for (const id of JSON.parse(readFileSync(new URL('../web/lessons/index.json', import.meta.url), 'utf8'))) {
    const lesson = JSON.parse(readFileSync(new URL(`../web/lessons/${id}.json`, import.meta.url), 'utf8'));
    for (const s of lesson.steps) assert.ok(route(edges, lesson.startScreen, s.screen), `${id}: ${s.screen}`);
  }
});
