import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, existsSync } from 'node:fs';

const web = new URL('../web/', import.meta.url);
const sw = readFileSync(new URL('sw.js', web), 'utf8');

test('the service worker precaches every script, so offline mode cannot silently lose one', () => {
  const listed = [...sw.slice(sw.indexOf("...['ai'"), sw.indexOf(".map(n =>")).matchAll(/'(\w+)'/g)].map(m => m[1]).sort();
  const onDisk = readdirSync(new URL('js/', web)).map(f => f.replace(/\.js$/, '')).sort();
  assert.deepEqual(listed, onDisk);
});

test('every fixed shell path exists, and /api is never cached', () => {
  const shell = [...sw.slice(0, sw.indexOf('...[')).matchAll(/'(\/[^']*)'/g)].map(m => m[1]);
  for (const p of shell) assert.ok(p === '/' || existsSync(new URL(p.slice(1), web)), p);
  assert.match(sw, /startsWith\('\/api\/'\)\) return/);
  assert.match(sw, /showhow-__BUILD_ID__/);
});

test('the manifest is installable: standalone, 192 and 512 icons that exist', () => {
  const m = JSON.parse(readFileSync(new URL('manifest.webmanifest', web), 'utf8'));
  assert.equal(m.display, 'standalone');
  assert.deepEqual(m.icons.map(i => i.sizes).sort(), ['192x192', '512x512']);
  for (const i of m.icons) assert.ok(existsSync(new URL(i.src.slice(1), web)), i.src);
});
