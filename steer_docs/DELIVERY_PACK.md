# Showhow Prototype — Delivery Pack

Last updated: 2026-11-28. Companion to `BUILD_SPEC.md` and `DESIGN_SPEC.md`.

## Sprint plan

About 25 focused hours over three 8-hour days, ordered so packaging can never fail and the engine comes before polish. The deadline isn't set yet; pin dates to these blocks once it is.

| Day | Block | Hours | Output | Done when |
| --- | --- | --- | --- | --- |
| 1 | 0. Skeleton and risk checks | 1 | Dockerfile, compose, nginx.conf, .env.example, placeholder page; 10-minute test of `hi-IN` voice and recognition output | Fresh clone + `docker compose up` shows a page on :8080 |
| 1 | 1. Phone shell and screens | 3 | All 11 screens as static sections with exact ids; home with decoys; banner | Every screen reachable by hand, no guide |
| 1 | 2. Engine, happy path | 4 | flows.json (send-photo), engine, overlay, caption; typed intent only | Typing "send a photo" reaches "You did this yourself." |
| 2 | 3. Recovery and cross-app routing | 3 | planner.js, chat-other, reassurance lines | All six recovery cases in the checklist pass |
| 2 | 4. Other two flows, data only | 2 | video-call and bigger-text in flows.json; `advanceOn: input`; text scale | All three flows complete; no engine edits needed for them |
| 2 | 5. Intent and voice | 3 | Matcher, unmatched chips, recognition, synthesis, language toggle, notices | Criteria 1–6 pass in Chrome |
| 3 | 6. PWA | 2 | Manifest, icons, sw.js with build-stamped cache, bundled font | Offline reload runs a flow; Chrome shows install |
| 3 | 7. Polish | 2 | Accessibility checklist, completion card, README | Design Spec accessibility checks all ticked |
| 3 | 8. Verification pass | 1.5 | Checklist below run from a fresh clone; file:line table filled | Every box ticked or a known gap written down |
| 3 | 9. Demo video | 2 | Recorded and uploaded, linked from README | Under 90 seconds, Chrome, audio clear |
| 3 | Buffer | 2 | — | Kept free for speech and service-worker surprises |

**If behind, cut in this order:** polish beyond the accessibility minimums → voice input (typed input plus spoken output still demos) → the video-call flow (two flows across two apps still prove the engine is data-driven).

**Never cut:** recovery, Docker, offline. They are what the judges check.

## Verification checklist

Run this from a fresh clone on a machine that has never opened the app, and write down the actual result of each line, not a summary.

**Container**

- [ ] `git clone` into an empty folder, no `.env`, `docker compose up`: main screen renders at `http://localhost:8080`.
- [ ] `PORT=9090 docker compose up` serves on 9090.
- [ ] `grep -rniE "api[_-]?key|secret|token" .` finds nothing real.

**Flows (type the intent, Chrome)**

- [ ] "send a photo" from home: Connect icon → Priya → paperclip → photo → send → "You did this yourself."
- [ ] "video call" from home: completes on the calling screen.
- [ ] "make the text bigger" from inside Connect: home button → Settings → Display → slider to 3 → completion; text visibly larger on home.
- [ ] "beti ko photo bhejni hai" and "बेटी को फ़ोटो भेजनी है" both start send-photo.

**Recovery**

- [ ] Send-photo step 1, tap Ravi: back arrow highlighted; back returns to step 1.
- [ ] Send-photo step 2, tap the video icon: red end-call highlighted; ending the call returns to step 2.
- [ ] Send-photo step 3, tap back in the gallery: paperclip highlighted again.
- [ ] Mid send-photo, press home: Connect icon highlighted.
- [ ] Bigger-text step 2, tap Sound: no screen change, reassurance line, same highlight.
- [ ] Home screen, tap a decoy icon: reassurance line, same highlight.
- [ ] In none of the above does anything turn red, shake or say "error".

**Language, intent, speech**

- [ ] Toggle to Hindi at step 3: caption and speech switch, step stays 3.
- [ ] "order pizza": unmatched message plus three chips; a chip starts its flow.
- [ ] Mic in Chrome: speak each intent once in English and once in Hindi.
- [ ] Open in Safari or Firefox: notice line shows; typed flows still complete.

**PWA**

- [ ] DevTools → Application: service worker activated, manifest has no errors, install icon appears.
- [ ] Network → Offline, reload: app loads and a typed flow completes.
- [ ] Rebuild the image after changing one caption: the new caption shows after one reload.

**Accessibility**

- [ ] Design Spec accessibility checklist, every line.
- [ ] Guide-never-acts grep from the Build Spec returns nothing.

**Report**

- [ ] Build Spec traceability table: file:line filled for every criterion.

## Demo video script

85 seconds, three beats: send-photo in Hindi with a deliberate wrong tap inside it, then bigger-text in English from the wrong app, then one closing line. The wrong tap goes in the middle of the main flow because it is the one moment a scripted walkthrough cannot fake.

| Time | On screen | Action | Voiceover |
| --- | --- | --- | --- |
| 0:00–0:08 | Stage, home screen, banner visible | None | "A parent new to a smartphone knows what they want to do. They don't know what it's called, or where it is." |
| 0:08–0:16 | Hindi selected; mic listening | Hold mic, say "beti ko photo bhejni hai" | (let the app speak) |
| 0:16–0:26 | Arrow on Connect icon, then Priya | Tap Connect, tap Priya | "It never taps for them. It points, says where in their language, and waits." |
| 0:26–0:42 | Chat, arrow on paperclip | Tap the video icon instead; calling screen appears; arrow moves calmly to the red end-call button; end call; arrow back on paperclip | "Tap the wrong thing and there's no error. It works out where you landed and walks you back." |
| 0:42–0:54 | Gallery, preview, send | Pick a photo, tap send | (let the app speak) |
| 0:54–1:00 | Completion card | Hold on "You did this yourself." | "They did it themselves. The goal is that next time they won't need it." |
| 1:00–1:14 | Toggle to English while still in Connect | Type "make the text bigger"; home button → Settings → Display → drag slider; press home to show larger text | "Different app, same engine. Every flow is data." |
| 1:14–1:25 | Stage with banner in view | None | "This is practice mode: a safe copy where nothing real moves. The same engine reads a real phone's accessibility tree next." |

**Recording setup**

- Chrome, 1920 × 1080, window maximised, bookmarks bar hidden, no other tabs.
- Check before recording: Hindi voice present, mic permission granted, system volume set so app speech and voiceover don't clash. Record voiceover separately and lay it over if the app's speech overlaps.
- Do at least three takes of the 0:26–0:42 beat. The call screen auto-advances to in-call after 3 s, so end the call within that window or end it from the in-call screen, which also works but runs longer.
- Replace the name in the voiceover and on the end card if the product is renamed before filming.

## Submission checklist

The brief's hard requirements first, then the things that make a judge's first five minutes go well.

**Required**

- [ ] Public GitHub repository.
- [ ] `docker-compose.yml` at the repo root.
- [ ] App starts and shows its main screen with no secret keys and no `.env`.
- [ ] `.env.example` present, documenting `PORT`.
- [ ] Demo video recorded and submitted.

**Strongly advised**

- [ ] README opens with the three-line quickstart, then "What to try".
- [ ] README states: built for Chrome on a laptop; voice needs Chrome and the network; typed input works everywhere, including offline.
- [ ] README has one paragraph saying this is the practice-mode simulator of an accessibility-service product, so the approximation reads as deliberate.
- [ ] Video link in the README.
- [ ] Product name final everywhere: manifest, `<title>`, `APP_NAME`, README, video end card.
- [ ] Test the fresh-clone run on a second machine, or at least a second user account.
- [ ] No large files in git (raw video, unused images). Check with `git count-objects -vH`.
- [ ] Licence file added if the rules ask for one; note the bundled font's SIL Open Font License either way.

## Risk register

Most of the risk sits in browser behaviour you don't control (speech, caching, fonts), not in your own code. Each has a fallback that keeps the demo working.

| Risk | Likelihood | Impact | Mitigation |
| --- | --- | --- | --- |
| Chrome speech recognition needs the network | Certain | Voice fails offline | Say so in README; typed input carries the offline criterion |
| No `hi-IN` speech voice on the filming or judging machine | Medium | Hindi audio missing | Check in Block 0; captions always on screen; film on a machine that has the voice |
| `hi-IN` recognition returns unexpected script or spelling | Medium | Hindi voice intents miss | Devanagari and romanised keywords; show the heard text so misses are visible |
| Service worker serves stale assets after a rebuild | Medium | Judge sees old build | Build-stamped cache name, `no-cache` on sw.js and index.html, rebuild test in checklist |
| Highlight misaligned after text scale or resize | Medium | Guide points at nothing | Re-measure on every input and resize; never CSS-transform the frame |
| Judge opens in Safari or over a LAN IP | Medium | No voice | Notice line; typed flows work; README says Chrome |
| Devanagari renders badly without system fonts | Low | Hindi captions look broken | Bundled Noto Sans Devanagari subset |
| Port 8080 already in use on judge's machine | Low | Container fails to start | `PORT` override documented in README and `.env.example` |
| Recovery block overruns | Medium | Main demo moment weak | Do Block 3 on day 2 morning; cut polish and voice before it |
| Hindi captions sound unnatural | Medium | Weakens the core pitch | Native-speaker read-through before filming |