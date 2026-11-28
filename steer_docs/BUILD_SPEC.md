# Showhow Prototype — Build Spec

Last updated: 2026-11-28

## Overview and scope

The prototype is a static PWA that simulates a phone running two invented apps, Connect (messaging) and Settings, with a guide layer that points at the next tap and never performs it. It is the real product's practice mode, presented as a deliberate stand-in for the Android accessibility-service build.

**In scope**

- Three flows: `send-photo` (main demo, 4 steps), `video-call` (2 steps), `bigger-text` (3 steps, in Settings).
- Wrong-tap recovery and cross-app routing, driven by the same planner.
- English and Hindi captions and speech, with a typed fallback that always works.
- Offline after first load; installable in Chrome.

**Out of scope**

- Payments, PINs, OTPs, real accounts, real personal data.
- Native code, a backend, a database, API keys, paid services.
- Real brand names, logos, colour schemes, or photos of real people.

**Guide boundaries (non-negotiable)**

- The guide never taps, types, drags, scrolls or submits. It highlights, speaks and waits.
- It asks for no personal detail. Nothing about the user is written to storage; language choice lives in memory only.
- A persistent banner reads: "Practice mode — this is a demo app, nothing is sent."

The product name will change, so it lives in exactly three places: `manifest.webmanifest` (`name`, `short_name`), the `<title>` in `index.html`, and `APP_NAME` in `js/i18n.js`.

## Runtime contract

These are exact. Everything else in this spec is a recommendation.

| Item | Requirement |
| --- | --- |
| App type | Static PWA. No backend, database, server-side code, API keys, paid services or app-initiated network calls. |
| Container | `Dockerfile` on `nginx:alpine`; `docker-compose.yml` serving on `localhost:8080`. `docker compose up` on a fresh clone works with zero further steps. |
| Env vars | None required. `.env.example` documents optional `PORT` (default 8080); compose uses `${PORT:-8080}`, so a missing `.env` changes nothing. |
| PWA | `manifest.webmanifest` with name, short name, theme and background colours, `display: standalone`, 192 px and 512 px icons. Service worker precaches the shell, serves it offline, versioned cache name, `skipWaiting()` + `clients.claim()`. Passes Chrome's installability check. |
| Speech in | Web Speech API, `en-IN` or `hi-IN` per the language toggle. |
| Speech out | `speechSynthesis`, same locale. |
| Fallback | A visible text input always accepts the same intents. Fully usable with no speech support. One-line notice when recognition is unavailable. |
| Required ids | `#mic-button`, `#text-intent-input`, `#lang-toggle`, `#phone-frame`, `#guide-overlay`, `#guide-caption`, `#home-screen` |
| Positioning | Every highlight placed at runtime from `getBoundingClientRect()` on the target. Never hardcoded coordinates. |
| Framework | Your choice. This spec assumes vanilla ES modules, no build step. |

**One conflict to name up front.** Chrome's `SpeechRecognition` sends audio to Google's speech service, so voice input needs the network even though the app makes no network calls itself. Voice input therefore does not work offline. The offline criterion is still met through typed input and on-screen captions. Say this in the README rather than letting a judge discover it.

## Architecture and file layout

The engine never knows how to reach a screen. It asks the planner on every screen change, and the planner reads only `flows.json` and the current screen.

```mermaid
flowchart LR
  input["Mic or text<br/>hold-to-talk or typed"] --> intent["Intent matcher<br/>phrase to flowId"]
  intent --> engine["Guide engine<br/>flowId + stepIndex"]
  engine --> output["Overlay + caption<br/>arrow, box, speech"]
  apps["Mock apps<br/>the user taps here"] --> router["Router<br/>one screen visible"]
  router -- "screenchange, taps" --> engine
  engine <-- "re-plan" --> planner["Planner<br/>recover and route"]
  flows["flows.json<br/>steps as data"] --> planner
```

The user taps the mock apps directly; the overlay sits on top with `pointer-events: none` and only draws.

```
showhow/
├── docker-compose.yml
├── Dockerfile
├── nginx.conf
├── .env.example
├── .dockerignore
├── README.md
└── app/
    ├── index.html            # shell; every screen is a <section data-screen>
    ├── manifest.webmanifest
    ├── sw.js
    ├── icons/                # icon-192.png, icon-512.png, maskable-512.png
    ├── fonts/                # Noto Sans Devanagari subset, woff2 (OFL)
    ├── img/                  # illustrated avatars, gallery placeholders (SVG)
    ├── css/app.css
    ├── data/flows.json
    └── js/
        ├── main.js           # boot and wiring
        ├── router.js         # screen switching, history, screenchange event
        ├── apps.js           # mock app behaviour: send photo, call timer, text size
        ├── engine.js         # step machine
        ├── planner.js        # recovery and cross-app routing
        ├── overlay.js        # arrow and highlight positioning
        ├── intent.js         # phrase to flowId
        ├── speech.js         # recognition and synthesis wrappers
        └── i18n.js           # UI strings, reassurance lines, APP_NAME
```

No bundler. Native ES modules load directly, which keeps the image small and the service worker's precache list readable.

## Screen router and app state

Every screen is a static `<section>` in `index.html`, hidden unless active. Navigation is declared in markup, so the mock apps need almost no code.

```html
<section class="screen" id="scr-chat" data-screen="chat" data-app="connect" data-exit="#btn-back" hidden>
  <button id="btn-back" data-back>…</button>
  <button id="btn-attach" data-goto="gallery">…</button>
</section>
```

- `router.show(screenId)` hides the old section, shows the new one, updates state, then on the next animation frame dispatches `screenchange` with `{screen, app, prev}`. Waiting one frame means layout is final before the overlay measures.
- One delegated click handler resolves `data-goto`, `data-back` and `#btn-home`. A history stack backs `data-back`.
- Opening an app from the home screen always lands on its entry screen (`chat-list`, `settings-list`). Real apps resume where they left off; the prototype does not, so routes stay predictable.
- `data-exit` names the control that leaves a screen (back arrow, or the end-call button where there is no back). The planner uses it.

**Screen inventory**

| Screen id | App | Entry or exit | Leads to |
| --- | --- | --- | --- |
| `home` | system | — | `#icon-connect` → `chat-list`, `#icon-settings` → `settings-list` |
| `chat-list` | connect | entry; exit `#btn-home` | `#contact-priya` → `chat`; any other contact → `chat-other` |
| `chat` | connect | exit `#btn-back` | `#btn-attach` → `gallery`; `#btn-video-call` → `calling` |
| `chat-other` | connect | exit `#btn-back` | same layout, another contact's name |
| `gallery` | connect | exit `#btn-back` | any `.gallery-photo` → `preview` |
| `preview` | connect | exit `#btn-back` | `#btn-send` → `chat-sent` |
| `chat-sent` | connect | exit `#btn-back` | Priya's chat with the new photo bubble |
| `calling` | connect | exit `#btn-end-call` | `in-call` after 3 s (app behaviour, not the guide) |
| `in-call` | connect | exit `#btn-end-call-2` | back to `chat` |
| `settings-list` | settings | entry; exit `#btn-back` | `#row-display` → `display`; other rows do nothing |
| `display` | settings | exit `#btn-back` | `#slider-text-size` changes text scale in place |

`chat-other` exists for a reason: if every contact opened the screen called `chat`, a wrong tap on Ravi would let the guide carry on and send the photo to Ravi. A distinct screen id makes the planner see the mistake.

**State** (in memory only, nothing persisted):

```js
const state = {
  screen: 'home', app: 'system', history: [],
  lang: navigator.language.startsWith('hi') ? 'hi' : 'en',
  textScale: 1,             // set by the Display slider, applied as --text-scale on #phone-frame
  sentPhoto: null,          // which photo was sent, for the chat-sent bubble
  flow: null                // { id } while a flow is active
};
```

## Guide engine: step machine

The engine holds a goal, not a position. On every `screenchange` it asks the planner "what should the user tap next from here?" Progression, recovery and cross-app routing are the same call, which is why recovery is not a special case bolted on later.

**States:** `idle` → `guiding` → `complete` → `idle`.

1. **Start.** `engine.start(flowId)` sets `state.flow = { id }`, calls the planner and shows its instruction.
2. **On `screenchange`.** If the final step is a tap step and the new screen equals its `expectedNextScreen`, go to `complete`. An input step completes only through step 4; otherwise arriving on Display would end bigger-text early. In every other case, re-plan and show the new instruction. If the instruction changed, speak it.
3. **On a tap inside `#phone-frame`** (capture phase, before the app handles it):
    - Ignore taps that are not on an interactive element (`button, a, input, [data-goto], [data-back], .tappable`). Tapping blank space is not a mistake.
    - If the element matches the instruction's `targetSelector` or `acceptSelector` (via `closest()`), do nothing. The app navigates; step 2 takes over.
    - Otherwise mark it a wrong tap. After 350 ms (enough for the app to react), say one reassurance line, then the current instruction again. If the screen changed, step 2 has already re-planned.
4. **On `input`** for a step with `advanceOn: "input"`: complete when the control's value reaches `threshold`.
5. **Complete.** Clear the overlay, show the completion card, speak its line, set `state.flow = null`.

The engine never calls `click()`, `focus()`, `scrollIntoView()` or sets a value on an app element. A code review check: `grep -nE "\.click\(|dispatchEvent|scrollIntoView|\.value *=" app/js/engine.js app/js/planner.js app/js/overlay.js` returns nothing.

**Starting a new intent mid-flow** replaces the active flow. **Unmatched intent mid-flow** leaves the active flow running and only shows the "I can teach" message.

## Grounding and overlay positioning

Targets are found by selector inside the active screen and measured every time they are drawn. This mirrors the production rule: anchor to identifiers, never coordinates.

- **Lookup:** `activeSection.querySelector(selector)`. Scoping to the active section stops a hidden screen's element from being measured.
- **Measure:** `t = target.getBoundingClientRect()` and `f = phoneFrame.getBoundingClientRect()`. Box position is `t.left - f.left - pad`, `t.top - f.top - pad`, size `t.width + 2*pad` by `t.height + 2*pad`, with `pad = 8`.
- **Arrow placement:** above the box by default. Below it if the box top is within 96 px of the frame top. Shift sideways so the arrow stays inside the frame.
- **Overlay:** `#guide-overlay` is absolutely positioned over `#phone-frame`, `pointer-events: none`, `aria-hidden="true"`.
- **Re-measure on:** `screenchange`, a `ResizeObserver` on `#phone-frame`, window `resize`, `scroll` (capture phase) inside screens, and every slider `input` (text scale moves layout). All funnel into one `requestAnimationFrame`-throttled `reposition()`.
- **No CSS transform on the phone frame.** Scaling the frame with `transform` makes measured rects and overlay offsets disagree. If the stage must shrink, change the frame's width and height instead.

**Target not found or zero-sized:** draw nothing, `console.warn` the selector and screen, and fall back to the planner's "go home" instruction. A missing target is a data bug, so the load-time validator (see Flow data) should catch it first.

**Visibility rule for content:** every target must be visible without scrolling at a 360 × 740 frame, including at the largest text scale. The guide never scrolls for the user, so content must be laid out so it never needs to.

## Wrong-tap recovery and cross-app routing

`planner.next(flow, state)` returns one instruction `{selector, captionEn, captionHi, kind}`, where `kind` is `step`, `exit`, `home` or `icon`. It checks three things in order; the first "yes" wins. Runs on every screen change and every wrong tap; each outcome waits for the user's own tap.

```mermaid
flowchart TD
  start["Screen changes or wrong tap"] --> q1{"Screen is a step in this flow?"}
  q1 -- yes --> o1["Point at that step's target<br/>(progress and recovery are the same case)"]
  q1 -- no --> q2{"Inside the flow's app?"}
  q2 -- yes --> o2["Point at the screen's exit<br/>(data-exit: back arrow, or red end-call)"]
  q2 -- no --> q3{"On the home screen?"}
  q3 -- yes --> o3["Point at the flow's app icon<br/>(last hop of cross-app routing)"]
  q3 -- no --> o4["Point at the home button<br/>(leave the wrong app first)"]
```

**Generic route captions** (used for `exit`, `home`, `icon`; step captions come from the flow data):

| Kind | Selector | English | Hindi |
| --- | --- | --- | --- |
| exit (back) | from `data-exit`, e.g. `#btn-back` | Top left, the back arrow | ऊपर बाईं तरफ, पीछे जाने वाला तीर |
| exit (call) | `#btn-end-call`, `#btn-end-call-2` | Bottom centre, the red button ends the call | नीचे बीच में, लाल बटन से कॉल ख़त्म होगी |
| home | `#btn-home` | Bottom of the phone, the round home button | फ़ोन के नीचे, गोल होम बटन |
| icon | `#icon-connect` | On the home screen, the blue Connect icon | होम स्क्रीन पर, नीला Connect वाला निशान |
| icon | `#icon-settings` | On the home screen, the grey gear | होम स्क्रीन पर, स्लेटी पहिये जैसा निशान |

**Reassurance lines**, picked in rotation so repeats don't sound robotic:

| English | Hindi |
| --- | --- |
| No problem. Let's go from here. | कोई बात नहीं, यहीं से आगे चलते हैं। |
| That's okay. Let's look again. | ठीक है, चलिए फिर से देखते हैं। |
| Nothing has gone wrong. | कुछ ग़लत नहीं हुआ। |

**Worked cases**

- Send-photo, step 1, user taps Ravi → `chat-other` → not a step, inside Connect → point at back → back on `chat-list` → step 1 again.
- Send-photo, step 2, user taps the video icon → `calling` → point at the red end-call button → `chat` → step 2 again.
- Bigger-text asked while inside Connect → point at home → `home` is step 1 of this flow → Settings icon.
- Bigger-text, step 2, user taps Sound → no screen change → same instruction, reassurance line, caption repeated.

## Intent matching

A small keyword matcher is enough for three tasks, and it can be explained in one sentence on stage. Code-switched input arrives in two scripts: `hi-IN` recognition returns Devanagari ("बेटी को फ़ोटो भेजनी है"), while typed input is usually romanised ("beti ko photo bhejni hai"). Each flow's keywords list both.

1. **Normalise:** lowercase, Unicode NFC, strip the nukta (so फ़ोटो and फोटो match), replace punctuation with spaces, collapse spaces. Keywords and phrases go through the same normalisation at load time.
2. **Exact phrase:** if the text contains any phrase from the flow's `match` list, that flow wins.
3. **Keyword score:** each flow has `required` and `support` keyword groups. A flow is a candidate only if a `required` keyword appears. Score = required hits × 2 + support hits.
4. **Pick:** highest score wins. A tie, or no candidate, returns unmatched.
5. **Alternatives:** recognition is asked for `maxAlternatives = 3`; try each in order and take the first match.

| Flow | Required (any) | Support |
| --- | --- | --- |
| `send-photo` | photo, pic, picture, image, tasveer, foto, फोटो, तस्वीर | send, bhej, bhejna, share, beti, priya, भेज, भेजनी, बेटी, प्रिया |
| `video-call` | video, वीडियो, विडियो | call, baat, dekh, कॉल, बात, देख |
| `bigger-text` | text, akshar, font, letters, likhai, अक्षर, लिखाई, शब्द | bada, badi, bigger, large, size, बड़ा, बड़े, साइज़ |

"Video" and "photo" in one sentence ("send a video") will score for both; the higher score wins and a tie goes to unmatched. That is acceptable for a demo: saying "I can teach these three things" is better than guessing wrong.

**Unmatched response** (caption, spoken, and three tappable chips that start each flow):

- EN: "I can't teach that yet. I can show you how to send a photo, make a video call, or make the text bigger."
- HI: "यह अभी मैं नहीं सिखा सकता। मैं फ़ोटो भेजना, वीडियो कॉल करना, या अक्षर बड़े करना सिखा सकता हूँ।"

The Hindi line uses a masculine first person (सकता). Pick one voice gender, match the Hindi TTS voice to it, and keep every line consistent.

## Speech in/out and language switching

Speech is an enhancement layered on a fully working text-and-caption app. Build it last and never let a speech failure block a flow.

**Recognition** (`speech.js`)

- `const SR = window.SpeechRecognition || window.webkitSpeechRecognition`. If absent: disable `#mic-button`, show the notice line, keep the text input.
- Settings: `lang = state.lang === 'hi' ? 'hi-IN' : 'en-IN'`, `interimResults = false`, `continuous = false`, `maxAlternatives = 3`.
- Press-and-hold: `pointerdown` starts, `pointerup` stops if held longer than 300 ms. A quick tap starts listening and lets recognition end on silence, so users who can't hold still get voice.
- Errors map to one calm line each: `not-allowed` (microphone blocked), `no-speech` (didn't hear anything), `network` (voice needs internet; type instead). No red, no modal.

**Synthesis**

- Load voices on `voiceschanged`; pick the first voice whose `lang` starts with `hi` or `en-IN`, preferring `localService === true` so speech can work offline when the OS has a local voice.
- `speechSynthesis.cancel()` before every `speak()`. Rate 0.9.
- No matching voice: stay silent and rely on the caption. Log once.
- Chrome only allows speech after a user gesture. Every first utterance follows a mic press or a typed submit, so this holds.

**Language toggle** (`#lang-toggle`)

- Sets `state.lang`, re-renders every visible string, cancels current speech and re-speaks the current instruction in the new language. The flow and step do not change.
- Next recognition session uses the new locale. A session already running finishes in the old one.
- Default comes from `navigator.language`; not saved between visits.

**Every spoken line is also on screen.** Speech is never the only channel, so a muted laptop, a missing Hindi voice or an offline recogniser costs nothing but the audio.

## Flow data: schema and all three flows

The engine reads only this file. Adding a task means adding an object here, never logic. Two fields extend the brief's model: `acceptSelector` (any of several elements counts as correct) and `advanceOn` (steps completed by changing a control rather than tapping).

| Field | Type | Meaning |
| --- | --- | --- |
| `flowId` | string | Unique id, also used by the intent chips |
| `app` | `connect` \| `settings` | App the flow lives in; drives cross-app routing |
| `titleEn`, `titleHi` | string | Name used in the unmatched message and chips |
| `match` | string[] | Exact phrases that select this flow |
| `keywords` | `{required[], support[]}` | Scored matching (see Intent matching) |
| `steps[].screen` | screen id | Screen this step is shown on; unique within a flow |
| `steps[].targetSelector` | CSS selector | Element the guide points at |
| `steps[].acceptSelector` | CSS selector, optional | Any match also counts as correct |
| `steps[].advanceOn` | `tap` (default) \| `input` | What completes the step |
| `steps[].threshold` | number, optional | For `input`: value that completes it |
| `steps[].captionEn`, `captionHi` | string | Position and colour first, label second |
| `steps[].expectedNextScreen` | screen id | Screen that confirms the step worked |

**Decision on the gallery step.** The brief targets `#photo-2` but its caption says "the first one in the second row". In a 3-column grid that picture is `#photo-4`. This spec points at `#photo-4` and accepts any `.gallery-photo`, which matches the caption "pick any picture".

```json
[
  {
    "flowId": "send-photo", "app": "connect",
    "titleEn": "Send a photo", "titleHi": "फ़ोटो भेजना",
    "match": ["send a photo", "photo bhejni hai", "share picture", "send photo to priya"],
    "keywords": {
      "required": ["photo", "pic", "picture", "image", "tasveer", "foto", "फोटो", "तस्वीर"],
      "support": ["send", "bhej", "bhejna", "share", "beti", "priya", "भेज", "भेजनी", "बेटी", "प्रिया"]
    },
    "steps": [
      { "screen": "chat-list", "targetSelector": "#contact-priya",
        "captionEn": "Second name in the list — tap Priya",
        "captionHi": "सूची में दूसरा नाम — प्रिया पर दबाइए",
        "expectedNextScreen": "chat" },
      { "screen": "chat", "targetSelector": "#btn-attach",
        "captionEn": "Bottom left, the paperclip",
        "captionHi": "नीचे बाईं तरफ, क्लिप का निशान",
        "expectedNextScreen": "gallery" },
      { "screen": "gallery", "targetSelector": "#photo-4", "acceptSelector": ".gallery-photo",
        "captionEn": "Pick any picture — try the first one in the second row",
        "captionHi": "कोई भी तस्वीर चुनिए — जैसे दूसरी पंक्ति की पहली",
        "expectedNextScreen": "preview" },
      { "screen": "preview", "targetSelector": "#btn-send",
        "captionEn": "Bottom right, the blue send arrow",
        "captionHi": "नीचे दाईं तरफ, नीला तीर",
        "expectedNextScreen": "chat-sent" }
    ]
  },
  {
    "flowId": "video-call", "app": "connect",
    "titleEn": "Make a video call", "titleHi": "वीडियो कॉल करना",
    "match": ["video call", "video call karna hai", "call priya on video"],
    "keywords": {
      "required": ["video", "वीडियो", "विडियो"],
      "support": ["call", "baat", "dekh", "कॉल", "बात", "देख"]
    },
    "steps": [
      { "screen": "chat-list", "targetSelector": "#contact-priya",
        "captionEn": "Second name in the list — tap Priya",
        "captionHi": "सूची में दूसरा नाम — प्रिया पर दबाइए",
        "expectedNextScreen": "chat" },
      { "screen": "chat", "targetSelector": "#btn-video-call",
        "captionEn": "Top right, the camera next to her name",
        "captionHi": "ऊपर दाईं तरफ, नाम के पास कैमरे का निशान",
        "expectedNextScreen": "calling" }
    ]
  },
  {
    "flowId": "bigger-text", "app": "settings",
    "titleEn": "Make the text bigger", "titleHi": "अक्षर बड़े करना",
    "match": ["make the text bigger", "bigger text", "akshar bade karne hain"],
    "keywords": {
      "required": ["text", "akshar", "font", "letters", "likhai", "अक्षर", "लिखाई", "शब्द"],
      "support": ["bada", "badi", "bigger", "large", "size", "बड़ा", "बड़े", "साइज़"]
    },
    "steps": [
      { "screen": "home", "targetSelector": "#icon-settings",
        "captionEn": "On the home screen, the grey gear — Settings",
        "captionHi": "होम स्क्रीन पर, स्लेटी पहिये जैसा निशान — सेटिंग्स",
        "expectedNextScreen": "settings-list" },
      { "screen": "settings-list", "targetSelector": "#row-display",
        "captionEn": "First row, with the sun — Display",
        "captionHi": "पहली पंक्ति, सूरज के निशान वाली — डिस्प्ले",
        "expectedNextScreen": "display" },
      { "screen": "display", "targetSelector": "#slider-text-size",
        "advanceOn": "input", "threshold": 3,
        "captionEn": "Middle of the screen — slide the round dot to the right",
        "captionHi": "स्क्रीन के बीच में — गोल बिंदु को दाईं तरफ खिसकाइए",
        "expectedNextScreen": "display" }
    ]
  }
]
```

**Load-time validator** (`engine.js`, runs once at boot, logs to console): every `screen` and `expectedNextScreen` exists as a `data-screen`; every `targetSelector` resolves inside its screen; no screen repeats within a flow; every `input` step has a `threshold`; all seven required ids exist. It catches typos before they become a silent missing highlight during filming.

Have a native Hindi speaker read every `captionHi` aloud before filming. They are written to describe position and colour; whether they sound natural is a separate check.

## PWA and offline

The app loads once online, then runs fully from the service worker cache. The build stamps the cache name so every rebuild replaces old assets.

**manifest.webmanifest**

```json
{
  "name": "Showhow — practice mode",
  "short_name": "Showhow",
  "start_url": "/",
  "scope": "/",
  "display": "standalone",
  "background_color": "#F4F1EA",
  "theme_color": "#2F5BEA",
  "icons": [
    { "src": "/icons/icon-192.png", "sizes": "192x192", "type": "image/png" },
    { "src": "/icons/icon-512.png", "sizes": "512x512", "type": "image/png" },
    { "src": "/icons/maskable-512.png", "sizes": "512x512", "type": "image/png", "purpose": "maskable" }
  ]
}
```

**sw.js**

```js
const CACHE = 'showhow-__BUILD_ID__';          // replaced at image build
const SHELL = ['/', '/index.html', '/manifest.webmanifest', '/css/app.css',
  '/data/flows.json', '/js/main.js', '/js/router.js', '/js/apps.js', '/js/engine.js',
  '/js/planner.js', '/js/overlay.js', '/js/intent.js', '/js/speech.js', '/js/i18n.js',
  /* every icon, font and image file, listed explicitly */];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys()
    .then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k))))
    .then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET') return;
  e.respondWith(caches.match(e.request, { ignoreSearch: true })
    .then(hit => hit || fetch(e.request))
    .catch(() => e.request.mode === 'navigate' ? caches.match('/index.html') : undefined));
});
```

- Register from `main.js` after `load`. Any file missing from `SHELL` makes `addAll` reject and the worker never installs, so keep the list in step with the folder.
- Fonts: system fonts can't be relied on for Devanagari on every judge's machine, and Google Fonts would be a network call. Bundle a Noto Sans Devanagari woff2 subset (SIL Open Font License) and precache it.
- Offline check: load once, open DevTools → Application → Service workers and confirm it is activated, then Network → Offline, reload, run a flow by typing.
- Installability check: DevTools → Application → Manifest shows no errors, and the install icon appears in the address bar.

## Docker and repo

Four small files make `docker compose up` work on a fresh clone with nothing else.

**Dockerfile**

```dockerfile
FROM nginx:alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY app/ /usr/share/nginx/html/
RUN sed -i "s/__BUILD_ID__/$(date +%s)/" /usr/share/nginx/html/sw.js
EXPOSE 80
```

**docker-compose.yml**

```yaml
services:
  app:
    build: .
    ports:
      - "${PORT:-8080}:80"
    restart: unless-stopped
```

**nginx.conf**

```nginx
server {
  listen 80;
  root /usr/share/nginx/html;
  index index.html;

  location / { try_files $uri $uri/ /index.html; }

  # the browser must always re-check these, or old code survives a rebuild
  location = /sw.js      { add_header Cache-Control "no-cache"; }
  location = /index.html { add_header Cache-Control "no-cache"; }

  location ~* \.webmanifest$ {
    types { } default_type application/manifest+json;
  }
}
```

**.env.example**

```
# Optional. Host port for the app. Defaults to 8080 if unset.
PORT=8080
```

**.dockerignore:** `.git`, `docs/`, `*.md` except `README.md`, any video files.

**README.md** opens with exactly this, then a "What to try" list:

```
git clone <repo-url> && cd <repo>
docker compose up
open http://localhost:8080 in Chrome
```

What to try: say or type "send a photo", "video call", "make the text bigger"; mid-flow, tap the wrong thing on purpose; switch language mid-flow. Add one line on voice: Chrome only, needs the network, typed input works everywhere.

## Acceptance criteria traceability

Each criterion from the brief maps to one owning module. Fill in the last column with file and line once built; the brief asks for exactly that in the final report.

| # | Criterion | Owning module | How it is met | File:line |
| --- | --- | --- | --- | --- |
| 1 | Intent to first step | `intent.js`, `engine.start()` | Match → planner → highlight + caption + speech; nothing advances without a tap | |
| 2 | Progression to "You did this yourself." | `engine.js` on `screenchange` | Re-plan each screen; final step's expected screen opens the completion card | |
| 3 | Wrong-tap recovery | `engine.js` tap handler, `planner.js` | No error state; reassurance line; planner re-points from the actual screen | |
| 4 | Cross-app routing | `planner.js` | Not in the flow's app → home button → app icon | |
| 5 | Language switch mid-flow | `i18n.js`, `#lang-toggle` handler | Re-render and re-speak; `state.flow` untouched | |
| 6 | Unmatched intent | `intent.js`, caption | Plain message naming the three tasks, plus chips | |
| 7 | Offline | `sw.js` | Precached shell; typed input + captions work with network off | |
| — | No hardcoded coordinates | `overlay.js` | All positions from `getBoundingClientRect()` | |
| — | Guide never acts | `engine.js`, `planner.js`, `overlay.js` | Grep check in Guide engine returns nothing | |
| — | Required ids present | `index.html` | `document.querySelector` on all 7 ids in the boot validator | |

## Open questions

Decisions this spec made that may be overturned, and things still unknown.

- [ ] **Voice and offline.** Voice input needs the network in Chrome. Accept and state it in the README (this spec's position), or drop the offline claim for voice explicitly in the pitch?
- [ ] **Gallery target.** Spec uses `#photo-4` (first in the second row of a 3-column grid) and accepts any photo. Confirm this over the brief's `#photo-2`.
- [ ] **Hindi voice gender.** Lines use masculine first person (सकता). Confirm, and check which `hi-IN` voice the filming machine has.
- [ ] **Default language.** From `navigator.language`, so most judges get English. Should the demo open in Hindi instead?
- [ ] **Priya's label.** Showing "Priya · Daughter" in the chat list makes "beti ko photo bhejni hai" land visibly. Keep it?
- [ ] **Product name.** Pending. Change it in the three places listed in Overview.