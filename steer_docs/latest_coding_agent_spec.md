# Showhow: build prompt for the coding agent

Paste this whole document into the coding agent as one prompt. It's self-contained. The reasoning, research and pitch live in `claude/showhow-v2-build-spec.md` and are not needed to build.

---

## Read first: the five rules everything else depends on

1. **The guide never taps, types, drags or submits on its own.** It highlights, speaks and waits, and the user's own tap always moves the task forward. (One exception: a tap that lands just outside the target still counts. See "Forgiving taps.")
2. **AI handles the words; recorded data decides where to point.** No AI output may ever choose or change which element is highlighted, which screen is expected next, or the screen graph.
3. **It must start with no keys.** `docker compose up` on a clean clone with no `.env` starts the single container and shows the main screen. With no Sarvam key, every feature falls back to offline behaviour.
4. **No sensitive data, anywhere.** No payments, PINs, OTPs, real people, real brands or real personal data. The server stores nothing, and the Sarvam key never reaches the browser.
5. **If a codebase already exists, extend it.** Don't rewrite working parts. Where existing code conflicts with this document, follow this document and list each conflict in your final report.

---

## 1. Goal

Build **Showhow**, a voice-first tutor that teaches older and first-time smartphone users in India to use their phone. It points at what to tap and talks them through it in their language, and the user's own hand does every action. It's a hackathon entry for the "Everyday access" track ("independence for elders and people with disabilities"). It will be judged from a recorded demo video and the running container.

**What to build:** a web app (PWA) showing a simulated practice phone with three invented apps, plus:
- **Learn mode:** the user speaks or types a goal, gets matched to a lesson, and is guided step by step by voice, with highlights, conversation, hands-free commands and wrong-tap recovery.
- **Teach mode:** a family member records a task by doing it in the practice phone while talking. AI cleans up the narration into a lesson, and the family member reviews, edits and saves it.
- **A FastAPI app in the same container** that serves the web app and provides `/api/*` routes, which call Sarvam AI for speech recognition, speech output and language understanding.

**Out of scope:** native mobile code, real accounts, databases, payments, a user login, analytics, anything that taps for the user.

---

## 2. Runtime contract (be exact; don't substitute)

### 2.1 One container
- **`docker-compose.yml` defines exactly one service, `app`**, built from the root `Dockerfile`.
  - It publishes `${PORT:-8080}:8000`.
  - Its environment includes `SARVAM_API_KEY: ${SARVAM_API_KEY:-}`.
  - Don't use `env_file`, so a missing `.env` can never break startup.
- **The `Dockerfile`** uses `python:3.12-slim` and installs `ffmpeg` with apt (needed to convert browser webm audio to wav for Sarvam). It installs `requirements.txt`, copies `api/` and `web/`, and runs `uvicorn api.main:app --host 0.0.0.0 --port 8000`.
- **`.env.example`** contains exactly:
  ```
  PORT=8080
  # Optional. Enables Sarvam speech recognition, voice and AI lesson writing.
  SARVAM_API_KEY=
  ```

### 2.2 How FastAPI serves both the API and the web app
Follow these five points exactly. Each one prevents a known failure.

1. **API routes first, static files last.** Put every API route on an `APIRouter` with prefix `/api`, and include it in the app *before* mounting the static files. Mount `StaticFiles` at `/` as the very last step. If the order is reversed, the static mount swallows `/api/...` requests and they return 404.
2. **`index.html` is served at `/`.** Mount with `StaticFiles(directory=WEB_DIR, html=True)`, where `WEB_DIR` is an absolute path resolved from the location of `api/main.py` (for example `Path(__file__).resolve().parent.parent / "web"`), not from the current working directory.
3. **Correct file types for the PWA.** Before mounting, call `mimetypes.add_type("application/manifest+json", ".webmanifest")` and `mimetypes.add_type("text/javascript", ".js")`. Without the first, Chrome may report the app as not installable.
4. **The service worker never caches `/api`.**
   - It precaches only the app shell (HTML, CSS, JS, icons, manifest) and `/lessons/*.json`.
   - Every request whose path starts with `/api/` bypasses the cache: always use the network, and let the request fail normally when offline, so the browser-side fallbacks take over.
   - Serve `sw.js` from the root (`/sw.js`, so its scope covers the whole app) with the header `Cache-Control: no-cache`, so updates are picked up.
5. **`ffmpeg` is installed in the image** (see §2.1) and is used only inside `/api/stt`.

### 2.3 Keeping the key secret
- Read `SARVAM_API_KEY` in exactly one place: `api/config.py`.
- Never write the key into any file under `web/`. Never return it in any response, header or error message, and never log it.
- **`GET /api/health`** returns only `{ "ok": true, "ai": <bool> }`, where `ai` is true only if a key is set.

### 2.4 Other runtime rules
- **The API is stateless.** No database, no files written, no logging of transcripts, audio or lesson content. It only relays requests to Sarvam.
- **All data lives in the browser.** Lessons and the accessibility profile are saved in IndexedDB (localStorage is acceptable). Preset lessons ship as static JSON in `web/lessons/`, served at `/lessons/`.
- **PWA requirements:**
  - `manifest.webmanifest` with name, short name, theme and background colours, `display: standalone`, and 192px and 512px icons
  - a service worker that precaches the app shell, uses a versioned cache name, calls `skipWaiting()` and `clients.claim()`, and follows §2.2 point 4
  - it must pass Chrome's installability check and load with the network disabled
- **Required element ids:** `#phone-frame`, `#home-screen`, `#guide-overlay`, `#guide-caption`, `#mic-button`, `#text-intent-input`, `#lang-toggle`, `#teach-toggle`, `#record-button`, `#lesson-review`, `#lesson-list`, `#ai-status`, `#access-panel`, `#handsfree-indicator`.
- **Implementation choices are yours:** front-end framework, file layout within `web/` and `api/`, state management and styling. Vanilla JS with ES modules is preferred, to keep the image small and avoid a build step. If something is genuinely ambiguous, write `NEEDS CLARIFICATION` in a code comment instead of inventing a dependency.

**Repo root:**
- `Dockerfile`
- `docker-compose.yml`
- `.env.example`
- `requirements.txt`
- `README.md`
- `api/`: the FastAPI app (`main.py`, `config.py`, the routes and the Sarvam client)
- `web/`: the static PWA (`index.html`, `manifest.webmanifest`, `sw.js`, scripts, styles, icons, `lessons/`)

The front end and back end stay separate in the code. They just run together in one container.

**The README must open with:**
1. a three-line quickstart: clone, `docker compose up`, open `http://localhost:8080`
2. a "what to try" list: the three lessons, a deliberate wrong tap, hands-free commands, Teach mode
3. a note that the mic needs Chrome on `localhost` or HTTPS, with typed input always available as a fallback

---

## 3. The practice phone (sandbox)

- A phone-shaped frame, `#phone-frame`, centred on screen, with a home screen showing two app icons: **Connect** and **Clock**.
- A persistent banner reads: **"Practice mode — this is a demo app, nothing is sent."**
- **Connect** is an invented messaging app with its own name and colours (no green), illustrated avatars and placeholder images. It must not resemble WhatsApp or any real app.
- **Clock** is a simple alarm app built as a wizard: every tap moves to a new screen. Time and label choices are chips. No scroll wheels, no typing.
- **Every interactive element** has a stable `data-sh-id`. Elements that need a spoken description also have `data-sh-icon` (an icon key such as `paperclip`, `send-arrow`, `video-camera`, `plus`, `clock`, `back`, `home`) and `data-sh-label` (the visible text).
- **A `nav-home` button** in the phone's bottom bar is always visible, and every app screen has a `btn-back`.

**Screens:**
- **Home:** `home`
- **Connect:** `connect.chat-list`, `connect.chat` (with Priya), `connect.gallery`, `connect.preview`, `connect.chat-sent`, `connect.calling`
- **Clock:** `clock.alarms`, `clock.pick-time`, `clock.pick-repeat`, `clock.pick-label`, `clock.review`, `clock.alarms-saved`. The last one shows the saved alarm: "8:00 AM · Roz · Dawai".

### 3.1 Screen graph
Each app declares the edges between its screens. This is the only map used for wrong-tap recovery.

```json
{
  "edges": [
    { "from": "home", "via": "app-connect", "to": "connect.chat-list" },
    { "from": "home", "via": "app-clock", "to": "clock.alarms" },
    { "from": "connect.chat-list", "via": "contact-priya", "to": "connect.chat" },
    { "from": "connect.chat", "via": "btn-attach", "to": "connect.gallery" },
    { "from": "connect.chat", "via": "btn-video-call", "to": "connect.calling" },
    { "from": "connect.gallery", "via": "photo-2", "to": "connect.preview" },
    { "from": "connect.preview", "via": "btn-send", "to": "connect.chat-sent" },
    { "from": "connect.chat", "via": "btn-back", "to": "connect.chat-list" },
    { "from": "connect.gallery", "via": "btn-back", "to": "connect.chat" },
    { "from": "connect.preview", "via": "btn-back", "to": "connect.gallery" },
    { "from": "connect.calling", "via": "btn-end-call", "to": "connect.chat" },
    { "from": "clock.alarms", "via": "btn-add-alarm", "to": "clock.pick-time" },
    { "from": "clock.pick-time", "via": "time-0800", "to": "clock.pick-repeat" },
    { "from": "clock.pick-repeat", "via": "repeat-daily", "to": "clock.pick-label" },
    { "from": "clock.pick-label", "via": "label-dawai", "to": "clock.review" },
    { "from": "clock.review", "via": "btn-save-alarm", "to": "clock.alarms-saved" },
    { "from": "clock.pick-time", "via": "btn-back", "to": "clock.alarms" },
    { "from": "clock.pick-repeat", "via": "btn-back", "to": "clock.pick-time" },
    { "from": "clock.pick-label", "via": "btn-back", "to": "clock.pick-repeat" },
    { "from": "clock.review", "via": "btn-back", "to": "clock.pick-label" },
    { "from": "*", "via": "nav-home", "to": "home" }
  ]
}
```

Add any other decoy elements you like, such as other contacts, other photos, other times like `time-0700`, or other labels. Decoys should change state sensibly or do nothing, but must never break the sandbox.

---

## 4. Data schemas

### 4.1 Lesson (`showhow.lesson/2`): the only thing the guide reads

```json
{
  "schema": "showhow.lesson/2",
  "lessonId": "medicine-reminder",
  "source": "preset",
  "createdBy": "family",
  "createdAt": "2026-11-30T12:00:00+05:30",
  "appId": "clock",
  "title": { "hi": "रोज़ दवाई का अलार्म लगाना", "en": "Set a daily medicine reminder" },
  "triggers": [
    { "text": "दवाई का अलार्म लगाना है", "lang": "hi" },
    { "text": "subah goli yaad dilana", "lang": "hi-Latn" },
    { "text": "set medicine reminder", "lang": "en" }
  ],
  "startScreen": "home",
  "steps": [
    {
      "stepId": "s1",
      "screen": "home",
      "target": "app-clock",
      "action": "tap",
      "expectNext": "clock.alarms",
      "descriptor": { "region": "top-right", "colour": "orange", "icon": "clock" },
      "narration": { "raw": "", "clean": { "hi": "", "en": "" } },
      "caption": { "hi": "ऊपर दाईं तरफ़, नारंगी घड़ी पर दबाइए", "en": "Top right, tap the orange clock" },
      "captionSource": "template"
    }
  ],
  "completion": { "hi": "आपने यह ख़ुद किया!", "en": "You did this yourself!" },
  "flags": { "sensitiveContentDetected": false }
}
```

- `source` is `preset` or `recorded`. `captionSource` is `ai`, `template` or `edited`. `lang` is `hi`, `hi-Latn` or `en`.
- `screen`, `target`, `expectNext` and `descriptor` come only from presets or recordings. They are never AI output.

**Ship three presets in `web/lessons/`:**

| lessonId | App | Steps (screen → target → expectNext) |
|---|---|---|
| `send-photo` | connect | home→`app-connect`→chat-list; chat-list→`contact-priya`→chat; chat→`btn-attach`→gallery; gallery→`photo-2`→preview; preview→`btn-send`→chat-sent |
| `video-call` | connect | home→`app-connect`→chat-list; chat-list→`contact-priya`→chat; chat→`btn-video-call`→calling |
| `medicine-reminder` | clock | home→`app-clock`→alarms; alarms→`btn-add-alarm`→pick-time; pick-time→`time-0800`→pick-repeat; pick-repeat→`repeat-daily`→pick-label; pick-label→`label-dawai`→review; review→`btn-save-alarm`→alarms-saved |

Give each preset Hindi and English captions that describe position and colour, plus at least 8 triggers covering `hi`, `hi-Latn` and `en`. Examples: "beti ko photo bhejni hai", "Priya ko tasveer bhejo", "video call karna hai", "dawai ka alarm".

### 4.2 Recording (`showhow.recording/1`): produced by Teach mode

```json
{
  "schema": "showhow.recording/1",
  "appStart": "home",
  "events": [
    { "seq": 1, "t": 1830, "type": "tap", "screen": "home", "target": "app-clock",
      "rect": [212, 64, 56, 56], "descriptor": { "region": "top-right", "colour": "orange", "icon": "clock" } },
    { "seq": 2, "t": 1902, "type": "screen", "screen": "clock.alarms" }
  ],
  "narrationChunks": [ { "beforeSeq": 1, "text": "haan toh pehle ye orange clock wala dabao" } ]
}
```

**Narration is recorded in chunks that break at each tap.** Whatever is said between tap *i−1* and tap *i* belongs to step *i*. Speech after the last tap goes to the completion notes. Each step's `expectNext` is the next `screen` event after its tap.

### 4.3 Descriptors (computed in the browser, used for template captions)
- **`region`:** the element's centre within a 3×3 grid of the phone screen: `top-left`, `top`, `top-right`, `left`, `centre`, `right`, `bottom-left`, `bottom`, `bottom-right`.
- **`colour`:** the computed background colour (or icon colour if the background is transparent), snapped to the nearest of: blue, green, red, orange, yellow, purple, grey, white, black.
- **`icon`:** from `data-sh-icon`.
- Keep a small Hindi/English dictionary for every region, colour and icon value.
- **Template captions:** Hindi `{region}, {colour} {icon} पर दबाइए`; English `{Region}, tap the {colour} {icon}`.

### 4.4 Accessibility profile (`showhow.access/1`)

```json
{ "schema": "showhow.access/1", "handsFreeHelp": true, "forgivingTaps": true, "tapZonePadding": 24,
  "zoomToTarget": false, "largeCaptions": false, "highContrast": false, "vibrateOnStep": true, "speechPace": 1.0 }
```

---

## 5. Guidance engine (deterministic; no AI involved)

**States:** `idle → listening → matched → guiding(i) ⇄ detour → complete`, plus `unmatched` (lists the available lessons and asks again).

- **Guiding:**
  - Draw an arrow and a pulsing ring in `#guide-overlay` on the step's target. Position it from `getBoundingClientRect()` and reposition on resize and scroll. Never hard-code coordinates.
  - Show the caption in `#guide-caption` and speak it.
  - Advance only when the sandbox reports that the screen has become `expectNext`.
- **Forgiving taps:** while guiding, if `forgivingTaps` is on, a tap within `tapZonePadding` px outside the target's rectangle is forwarded to the target as if the user had hit it. Taps further away go to whatever element they land on.
- **Wrong tap or wrong screen** (the screen changes to something other than `expectNext`):
  1. Speak a short reassuring line ("Koi baat nahi, main dikhata hoon" / "No problem, let me show you"). Never show an error state, error colour or error sound.
  2. If the current screen is the `screen` of some step in the lesson, jump to that step.
  3. Otherwise, run a breadth-first search on the screen graph from the current screen to the current step's screen. Guide the user through that route as temporary detour steps, with template captions built from each `via` element's descriptor. Then resume the lesson.
- **Cross-app:** a lesson always begins at `startScreen`. If the user is elsewhere, the engine routes them there first using the same detour mechanism.
- **Language toggle:** changing `#lang-toggle` mid-lesson re-renders and re-speaks the current caption without restarting.
- **Completion:** show a card reading **"Aapne ye khud kiya! / You did this yourself!"**. Then a small mock family notification slides in inside the sandbox: "Papa ne khud kiya ✓ — {lesson title}". Nothing is sent anywhere.

---

## 6. Learn mode and hands-free help

- **`#mic-button`** is labelled **"Madad bulao / Call for help"**, with clear listening and resting states. Pressing it once captures the user's request.
- **`#text-intent-input`** is always visible and accepts the same requests. It's a plain text field, so dictation tools such as Wispr Flow work with it.
- The request goes to intent matching (§8.3), which returns a lesson or a clarifying question.
- **Hands-free:** if `handsFreeHelp` is on, the microphone stays open from the moment a lesson is matched until it completes or stops.
  - `#handsfree-indicator` shows "Sun raha hoon / Listening".
  - Listening pauses while the guide is speaking, so it never hears itself.
  - Recognition restarts automatically whenever it ends.
- **Voice commands while guiding**, interpreted by `/api/assist` with a keyword fallback:

| Examples | Intent | Effect |
|---|---|---|
| aage, next, ab kya | `next` | Re-read the current step. Never skip a step. |
| dobara, phir se bolo, repeat | `repeat` | Re-speak the caption |
| dheere, slowly | `slower` | Lower `speechPace` by 0.15 (minimum 0.6), keep it, and re-speak |
| ruko, wait | `pause` | Dim the highlight and stop speaking |
| chalo, continue | `resume` | Restore the highlight and re-speak |
| band karo, stop | `stop` | End the lesson politely |
| galti ho gayi, galat dab gaya | `wrong_tap` | Reassure the user; the engine checks the current screen and recovers |
| anything mentioning PIN, OTP or password | (fixed) | Always say exactly: "Showhow kabhi PIN ya OTP nahi poochta. Ise kisi ko na batayein." |

---

## 7. Teach mode (lesson designer)

1. **`#teach-toggle`** switches to "Sikhao / Teach". The phone frame changes colour, a "Teaching" badge appears, and the phone resets to `home`.
2. **`#record-button`** starts recording. Each tap inside the phone is captured with its target, rect and descriptor, along with each screen change. Taps still work normally while recording.
3. **Narration:**
   - With AI on, the browser records audio with `MediaRecorder` and cuts a new chunk at each tap. Each chunk is sent to `/api/stt`.
   - With AI off, the browser's speech recognition text is chunked the same way.
   - If neither is available, record without narration.
4. **Stop:** pressing stop builds the recording (§4.2) and sends it to `/api/lesson/compose`. With AI off, captions are built locally from templates.
5. **Review (`#lesson-review`):** for each step, show:
   - a thumbnail or label of the screen with the target outlined
   - the raw narration in grey
   - editable Hindi and English captions (an edit sets `captionSource: "edited"`)

   Also show the trigger phrases as editable chips, and a warning badge on any step whose narration contained PIN, OTP, password, CVV, Aadhaar or 4 or more consecutive digits.
6. **Buttons:** **Try it** (runs the lesson in Learn mode), **Save** (adds it to `#lesson-list` with a "Recorded by family" badge), **Export JSON**, **Import JSON**.

---

## 8. API routes (FastAPI → Sarvam, same container)

**General:**
- All routes live on the `/api` router (§2.2 point 1).
- Put all Sarvam settings in `api/config.py`: base URL `https://api.sarvam.ai`, model ids, speaker, timeouts, and the key (read from the environment, §2.3).
- **Check Sarvam's current docs before coding.** Model ids change: `saarika` is being deprecated in favour of `saaras`, and `sarvam-m` has been retired from chat. Use `https://docs.sarvam.ai/llms.txt`, or install Sarvam's agent skills (`npx skills add sarvamai/skills`).
- Every route must return a valid fallback response when the key is missing or Sarvam fails (timeout 8s). Never return a 500 to the browser. Return `{ "fallback": true, ... }` so the UI knows.
- Strip any reasoning or "think" blocks from model output before parsing.

### 8.1 `POST /api/stt`
- **Request:** multipart `audio` (webm/opus from `MediaRecorder`) plus `langHint` (`hi-IN` | `en-IN` | `unknown`).
- **Processing:** if Sarvam needs wav, convert the audio with the `ffmpeg` installed in the image, in memory or in a temporary file that's deleted immediately.
- **Upstream:** `POST https://api.sarvam.ai/speech-to-text`, header `api-subscription-key`, multipart `file` plus `model` (current Saaras model; use a mode that outputs mixed Hindi and English text, e.g. `codemix`, if available) plus `language_code`. The REST endpoint is for clips under 30 seconds, which is fine because narration is chunked per tap.
- **Response:** `{ "text": "...", "lang": "hi-IN" }`.

### 8.2 `POST /api/tts`
- **Request:** `{ "text": "...", "lang": "hi-IN", "pace": 1.0 }`.
- **Upstream:** `POST https://api.sarvam.ai/text-to-speech`, header `api-subscription-key`, JSON `{ text, target_language_code, model: <current Bulbul model>, speaker, pace }`, with pace clamped to 0.5–2.0.
- **Response:** `audio/wav` bytes. Decode the base64 audio from Sarvam's JSON response as its docs specify.
- **Browser fallback:** `speechSynthesis` with `hi-IN` / `en-IN` and the same pace.

### 8.3 `POST /api/intent`
- **Request:** `{ "utterance": "...", "lang": "hi", "lessons": [ { "lessonId", "title", "triggers" } ] }`.
- **Upstream:** `POST https://api.sarvam.ai/v1/chat/completions`, header `api-subscription-key`, `model: "sarvam-105b"` (or the current Sarvam chat model), temperature 0.2. The prompt asks for strict JSON only.
- **Response:** `{ "lessonId": "<one of the given ids or null>", "confidence": 0..1, "clarify": { "hi": "...", "en": "..." } | null }`.
- **Server validation:** any `lessonId` not in the input list becomes null. If confidence is below 0.6, return `clarify` naming the top two lessons.
- **Fallback (also implemented in the browser, for offline use):** normalise text (lowercase, strip punctuation, map common Devanagari and romanised Hindi words through a small transliteration table), then score token overlap against every trigger. The best score above a threshold wins.

### 8.4 `POST /api/lesson/compose`
- **Request:** a recording (§4.2) with descriptors and the narration text per step, plus `targetLangs: ["hi","en"]`.
- **The LLM is asked only to:**
  - rewrite each step's narration into one calm instruction of 90 characters or fewer per language, describing position and colour, using the descriptor as ground truth and dropping false starts and filler
  - generate 8 to 12 trigger phrases across `hi`, `hi-Latn` and `en`
  - write a title and a completion line
- **Response:** `{ "title": {hi,en}, "triggers": [ {text,lang} ], "steps": [ { "index": n, "caption": {hi,en} } ], "completion": {hi,en} }`.
- **Server validation:**
  - indices must match the input exactly
  - only `caption` is taken from each step
  - captions over 90 characters, or containing 4 or more consecutive digits, are replaced by the template caption
  - if the JSON fails to parse, return template captions for everything with `fallback: true`

  The browser then merges these captions into steps whose `screen`, `target`, `expectNext` and `descriptor` came from the recording.

### 8.5 `POST /api/assist`
- **Request:** `{ "utterance", "lessonId", "stepIndex", "screen", "descriptor", "caption", "lang" }`.
- **Response:** `{ "intent": "next|repeat|slower|explain|pause|resume|stop|wrong_tap|other", "reply": { "<lang>": "..." } }`.
- For `explain` ("ye neela wala kya hai?" / "what's this blue one?"), the reply uses only the descriptor and caption.
- **Fixed rule, applied before any model call:** an utterance mentioning PIN, OTP or password returns the fixed line from §6.
- **The response never contains a target.** The browser ignores any field other than `intent` and `reply`.
- **Fallback:** the keyword table from §6.

---

## 9. UI and accessibility

**General UI:**
- Body text at least 18px, tap targets at least 48px, high contrast, and a gentle pulse on highlights (never flashing).
- Captions describe position and colour, not just the English label.
- **`#ai-status` chip:** "AI: on (Sarvam)" or "AI: off (offline mode)", from `/api/health`. If the health call itself fails (offline), show "AI: off (offline mode)".
- If speech recognition isn't available, show a one-line notice and point to the typed input. Never fail silently.
- **`#lesson-list`** shows all lessons with badges ("Preset" or "Recorded by family") and a play button for each.

**`#access-panel`** has toggles saved to the profile (§4.4):

| Feature | Behaviour | Default |
|---|---|---|
| Hands-free help | §6 | on |
| Forgiving taps | §5 | on |
| Zoom to target | While guiding, scale the phone view to about 1.6× centred on the target; ease back after the step | off |
| Large captions | Caption text 28px or larger | off |
| High contrast | Thick yellow highlight ring on a dark scrim | off |
| Vibrate on step | `navigator.vibrate(80)` on each step change, where supported | on |

---

## 10. Acceptance criteria: verify every one and report the evidence

1. On a clean clone with no `.env`, `docker compose up` starts the single `app` container, and the main screen renders at `http://localhost:8080` with `#ai-status` showing "off".
2. `GET /api/health` returns JSON (not the web app's HTML), proving the API routes are registered before the static mount. `GET /` returns `index.html`. `GET /manifest.webmanifest` has content type `application/manifest+json`.
3. With `SARVAM_API_KEY` set, `#ai-status` shows "on", and `/api/stt`, `/api/tts`, `/api/intent`, `/api/lesson/compose` and `/api/assist` each return real Sarvam-backed results.
4. A search of `web/`, all API responses and the container logs finds no trace of the key's value.
5. All three preset lessons run to their completion card from a typed request, with AI off. With AI on, they also run from a spoken request.
6. A deliberate wrong tap mid-lesson produces a reassuring line and recovery (a jump or a graph detour), with no error state.
7. Starting a Clock lesson while inside Connect routes the user home first.
8. Teach mode records the medicine-reminder task with narration. The review screen shows cleaned captions. After saving, a differently worded request ("subah goli yaad dilane wala alarm") finds it.
9. Editing a caption in review persists after a reload and shows `captionSource: "edited"`.
10. After a lesson starts, every voice command in §6 works without touching the help UI, with AI off and with AI on.
11. Mentioning OTP or PIN at any point produces the fixed line.
12. Changing the language mid-lesson re-speaks the current step without restarting.
13. With forgiving taps on, a tap 20px outside the target advances the step. A tap on a different element triggers recovery.
14. Each accessibility toggle visibly or physically takes effect and persists after a reload.
15. With the network disabled and the page reloaded, a preset lesson still runs, and no `/api/*` response was ever served from the service worker cache.
16. Chrome reports the app as installable.
17. No AI response can change a step's `target`, `screen` or `expectNext`. Demonstrate this with a unit test that feeds `/api/lesson/compose` a model reply containing extra fields, and checks that they're ignored.

---

## 11. How to finish

- **Plan first:** give a short architecture and folder plan, then build the complete working app. Wire every flow to real lesson data, with no stubbed handlers and no placeholder text. Include the Docker, PWA, README and preset lesson files. Don't stop partway.
- **Build in this order,** so a usable version exists early:
  1. the single-container skeleton (FastAPI serving `web/`, `/api/health`, Docker and compose)
  2. sandbox, engine and presets
  3. Teach mode
  4. Sarvam routes
  5. hands-free and accessibility
  6. verification
- **Final report:**
  - for each acceptance criterion, the actual result and the file and line that implements it (not a summary)
  - any conflicts with existing code
  - anything you found infeasible or contradictory, stated plainly instead of worked around

**Remember the five rules at the top:** the guide never acts for the user, AI never chooses where to point, everything starts with no keys, no sensitive data anywhere and the key never reaches the browser, and extend existing code instead of rewriting it.