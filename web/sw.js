// Service worker: caches the app shell and the preset lessons so a lesson still runs with no network.
// It never touches /api: those requests go straight to the network and fail normally when offline, so the browser's
// own fallbacks take over. __BUILD_ID__ is stamped by the Dockerfile, so every build gets a fresh cache.
const CACHE = 'showhow-__BUILD_ID__';
const SHELL = [
  '/', '/index.html', '/css/app.css', '/manifest.webmanifest', '/icons/icon-192.png', '/icons/icon-512.png',
  '/data/screen-graph.json', '/lessons/index.json',
  '/icons/whatsapp.svg', '/icons/camera.svg', '/icons/google-maps.svg', '/icons/clock.svg', '/icons/settings.svg',
  '/icons/calc.svg', '/icons/notes.svg', '/icons/weather.svg', '/icons/files.svg',
  '/icons/phone.svg', '/icons/chrome.svg', '/icons/google-photos.svg', '/icons/yt-music.svg',
  ...['ai', 'apps', 'audio', 'access', 'commands', 'compose', 'descriptors', 'engine', 'forgive', 'handsfree', 'i18n', 'intent', 'lessons',
    'main', 'mic', 'overlay', 'phone', 'planner', 'recognize', 'router', 'speech', 'store', 'teach', 'validate'].map(n => `/js/${n}.js`)
];

self.addEventListener('install', event => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    const ids = await (await fetch('/lessons/index.json', { cache: 'no-store' })).json();
    await cache.addAll([...SHELL, ...ids.map(id => `/lessons/${id}.json`)]);
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    for (const key of await caches.keys()) if (key !== CACHE) await caches.delete(key);
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', event => {
  const url = new URL(event.request.url);
  if (event.request.method !== 'GET' || url.origin !== location.origin || url.pathname.startsWith('/api/')) return;   // not ours
  event.respondWith(caches.match(event.request, { ignoreSearch: true }).then(hit => hit ?? fetch(event.request)));
});
