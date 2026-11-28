# Showhow Prototype — Design Spec

Last updated: 2026-11-28. Companion to `BUILD_SPEC.md`.

## Design principles

The user is afraid one wrong tap costs money. Every visual choice should lower that fear.

1. **Point, never perform.** The guide's visuals sit on top of the app and never look like they can be tapped. The user's finger does every action.
2. **Position and colour before label.** Captions say where and what colour ("bottom right, the blue arrow") because the English label may be unreadable.
3. **Calm over alert.** No red for mistakes, no shaking, no flashing. A wrong tap gets the same visual tone as a right one.
4. **One thing at a time.** One highlight, one caption, one spoken line. Never two arrows.
5. **Big and close.** 18 px minimum text, 48 px minimum tap targets, captions large enough to read at arm's length.
6. **Familiar, not copied.** Connect has the shape every messaging app shares (chat list, paperclip, send arrow) with its own name and colours. No green, no logo, no double ticks.

## Visual system: colour, type, spacing

Three colour families with separate jobs: Connect blue belongs to the app, amber with a dark ring belongs only to the guide, warm neutrals belong to the stage. The guide's amber appears nowhere else, so the eye learns that amber means "here".

**Colour tokens** (CSS custom properties in `app.css`)

| Token | Hex | Used for | Contrast check |
| --- | --- | --- | --- |
| `--stage-bg` | #F4F1EA | Page behind the phone | — |
| `--phone-body` | #1B1B1F | Phone bezel and home bar | — |
| `--screen-bg` | #FFFFFF | App backgrounds | — |
| `--ink` | #1A1A1A | Primary text | about 17:1 on white |
| `--ink-quiet` | #555555 | Secondary text | about 7.5:1 on white |
| `--connect` | #2F5BEA | Connect header, icon, send button | white text about 5.5:1 |
| `--settings` | #5F6368 | Settings header and icon | white text about 6:1 |
| `--danger` | #D93025 | End-call button only, never errors | white icon about 4.8:1 |
| `--guide` | #F59E0B | Highlight border, arrow fill | about 2.2:1 on white, so never used alone |
| `--guide-ring` | #1A1A1A | Outline around every amber shape | carries the 3:1 UI contrast |
| `--banner-bg` | #FFF4D6 | Practice-mode banner | — |
| `--banner-ink` | #6B4E00 | Banner text | about 7:1 on banner bg |

Ratios are approximate calculations; confirm with a contrast checker once the CSS exists.

**Type**

- Stack: `"Noto Sans Devanagari", system-ui, -apple-system, "Segoe UI", Roboto, sans-serif`. Bundle the Devanagari font (see Build Spec, PWA); Latin falls back to the system font.
- Sizes: body 18 px (minimum anywhere), list names 20 px semibold, headers 20 px, guide caption 24 px, completion title 28 px.
- Line height 1.4 for English, 1.6 wherever Hindi can appear; Devanagari's upper marks clip at tighter spacing.
- App text scales with `--text-scale` (1, 1.15, 1.3, 1.45) set by the Display slider. Guide caption and controls outside the phone do not scale.

**Spacing and shape**

- 8 px grid. Screen padding 16 px. List rows 72 px tall.
- Corner radius 12 px on cards and buttons, 16 px on the completion card, full circle on icon buttons.
- Flat fills, no gradients or drop shadows except the guide's glow.

## Layout: stage, phone frame, controls

Nothing the guide owns sits inside the phone except the overlay. The caption lives beside it, because a caption card over the screen would cover the bottom-row targets (paperclip, send arrow) the flows point at.

```
+--------------------------------------------------------------------+
| App name                                     [#lang-toggle EN | HI] |
+--------------------------------------------------------------------+
| Practice mode — this is a demo app, nothing is sent.   (banner)    |
+--------------------------------------------------------------------+
|  +-------------+      +-------------------------------------------+ |
|  |  status bar |      | #guide-caption                   [replay] | |
|  |             |      | Step 2 of 4                                | |
|  |  #phone-    |      | Bottom left, the paperclip                 | |
|  |   frame     |      +-------------------------------------------+ |
|  | 360 x 740   |                                                    |
|  | screens +   |      ( mic )  #mic-button                          |
|  | #guide-     |               Hold and speak, or tap once          |
|  |  overlay    |                                                    |
|  |             |      [#text-intent-input: Or type what you want][Go]|
|  |    ( O )    |      notice line (only when voice is unavailable)  |
|  +-------------+                                                    |
|    #btn-home                                                        |
+--------------------------------------------------------------------+
```

- **Wide (≥ 900 px):** phone left, controls right, as drawn. Designed for 1920 × 1080 recording with the phone at its full 360 × 740.
- **Narrow (< 900 px):** banner, phone, then caption, mic and input stacked below. The caption gets `position: sticky; bottom: 0` so it stays visible.
- **Short viewports:** if the window is under 900 px tall, reduce the frame's width and height (not a CSS transform; see Build Spec, Grounding).
- **Phone chrome:** status bar strip (time, battery glyph, decorative), app area, and a bottom bar with the round `#btn-home`. Home is phone chrome, present on every screen.
- **Installed as a PWA on a real phone,** the simulated phone shows inside a real one. That is expected; the README should say the demo is designed for a laptop browser.

## Home screen

`#home-screen` (`data-screen="home"`) is a plain launcher with two working apps and three decoys. The decoys give a real chance of a wrong tap, which is what the recovery demo needs.

| Element | Id | Look | Behaviour |
| --- | --- | --- | --- |
| Status bar | — | 10:30, battery glyph, 24 px strip | Decorative |
| Connect icon | `#icon-connect` | 64 px rounded square, `--connect` blue, white speech-bubble glyph, label "Connect" | Opens `chat-list` |
| Settings icon | `#icon-settings` | 64 px rounded square, `--settings` grey, white gear glyph, label "Settings" | Opens `settings-list` |
| Decoys | `#icon-clock`, `#icon-camera`, `#icon-calculator` | Same size, muted pastel fills, simple glyphs | Do nothing; count as a wrong tap |
| Home button | `#btn-home` | Round, in the phone's bottom bar | Returns to `home` from anywhere |

- Grid: 4 columns, 24 px gaps, starting 48 px below the status bar. Connect first, Settings fourth, so their positions are easy to describe.
- Labels 18 px under each icon, `--ink` on a plain warm-white wallpaper (#FAF8F3). No photo wallpaper.
- Icon glyphs are simple inline SVG drawn for this project, not icon-library marks that resemble real apps.

## Connect app screens

Connect uses one blue header bar (56 px, `--connect`, white 20 px title) across every screen except calls. Each guided target sits exactly where its caption says it is.

**chat-list**

- Header: "Connect". Rows 72 px: 48 px illustrated initials avatar, name 20 px semibold, last message 18 px `--ink-quiet`.
- Rows in order: `#contact-ravi` Ravi, `#contact-priya` Priya · Daughter, `#contact-sunita` Sunita, `#contact-family` Family group. Priya must be second; the caption depends on it.
- Only Priya opens `chat`. The others open `chat-other` with their name.

**chat** (Priya) and **chat-other**

- Header: `#btn-back` (left arrow, top left), avatar, name. Top right: `#btn-video-call` (camera glyph) then `#btn-voice-call` (handset glyph), 48 px each.
- Messages: two incoming bubbles from Priya, e.g. "Papa, photo bhejna jab free ho" and "Kal ki photo". Incoming bubbles light grey, outgoing light blue (#E3EAFD).
- Bottom bar: `#btn-attach` paperclip at bottom left, a message field that does nothing, `#btn-msg-mic` at right. The field is a decoy, styled as a field, not focusable.

**gallery**

- Header: `#btn-back`, "Choose a photo". Grid 3 columns × 2 rows, `#photo-1` to `#photo-6`, class `gallery-photo`, square tiles about 104 px.
- Images: simple illustrated SVG scenes (sunrise, flowers, a birthday cake, a temple silhouette, a dog, a bowl of fruit). No photographs.

**preview**

- Dark background (#111). Selected image large and centred. `#btn-back` top left in white.
- `#btn-send`: 64 px blue circle with a white arrow, bottom right, 16 px from both edges.

**chat-sent**

- Priya's chat with a new outgoing bubble holding the chosen image and the word "Sent". No tick marks.

**calling**

- Full screen `--connect` blue. Large avatar, "Priya", "Video calling…". `#btn-end-call`: 72 px red circle, bottom centre.
- After 3 seconds it switches to `in-call`. This is the mock app's behaviour; the guide does nothing here.

**in-call**

- Illustrated remote tile filling the screen, small self tile top right (silhouette placeholder). Bottom row: `#btn-mute`, `#btn-camera`, `#btn-end-call-2` (red, centre).

## Settings app screens

Settings is deliberately plainer than Connect (grey header, white list) so the viewer sees the guide working in a second, different app.

**settings-list**

- Header 56 px `--settings` grey: `#btn-back` (returns home), title "Settings".
- Rows 64 px, 24 px icon on the left, label 20 px: `#row-display` (sun) "Display & text size", `#row-sound` (speaker) "Sound", `#row-wifi` (signal arcs) "Wi-Fi", `#row-battery` (battery) "Battery". Display must be first; its caption says "first row".
- Only Display navigates. The other rows do nothing and count as wrong taps.

**display**

- Header: `#btn-back`, "Display & text size".
- "Text size" label, then `#slider-text-size`: `<input type="range" min="1" max="4" step="1" value="1">` across the middle of the screen. A small "A" at the left end, a large "A" at the right.
- Slider styling: 8 px track, 32 px round thumb in `--settings` grey with a white border, a 48 px touch area around it.
- Preview card under the slider: "This is how your text will look." in 18 px × the current scale.
- Effect: each step sets `--text-scale` on `#phone-frame` (1, 1.15, 1.3, 1.45), so all app text grows at once. Reaching 3 completes the flow; going to 4 is fine too.

The result has to be obvious on video. In the video, press home after the completion card: the larger launcher labels and chat names are the visible payoff.

## Guide layer: arrow, highlight, caption, motion

The guide has three parts: a highlight ring on the target, an arrow pointing at it, and the caption card beside the phone. All three change together, and only together.

**Highlight ring**

- Target rect plus 8 px padding, radius 14 px (full circle for round buttons: use the target's own `border-radius` if it is 50%).
- 4 px `--guide` amber border with a 2 px `--guide-ring` outline outside it. The dark outline is what makes the ring visible on white, on blue headers and on the dark preview screen.
- Glow: amber `box-shadow` that breathes between 35% and 70% opacity over 1.6 s, ease-in-out. One gentle cycle, never a blink.
- Light spotlight: everything outside the ring dimmed by 15% black. Enough to focus attention without hiding where the user is.

**Arrow**

- 48 px solid amber arrow with a 2 px dark outline, 12 px away from the ring, pointing at its centre.
- Above the target by default; below when the target is within 96 px of the top. Moves 6 px back and forth along its own direction every 1.2 s.

**Caption card** (`#guide-caption`)

- Light amber tint background, 2 px amber border, 16 px radius.
- Top line 18 px `--ink-quiet`: "Step 2 of 4" / "चरण 2 / 4". Replay button (speaker glyph, 48 px) top right.
- Instruction 24 px `--ink`, at most two lines.
- After a wrong tap, a reassurance line in 18 px `--ink-quiet` appears above the instruction for 3 s, then fades.
- `aria-live="polite"` so screen readers announce changes.

**Motion**

- Step change: ring and arrow fade out over 120 ms, move, fade in over 200 ms. No sliding across the screen.
- Wrong tap: no shake, no colour change, no sound effect. Only the spoken and written reassurance.
- `prefers-reduced-motion: reduce`: no glow cycle, no arrow bob, instant moves.
- Nothing flashes more than three times per second anywhere.

## Input states: mic, text, language toggle

The mic has five states, and each one has words as well as a look, so nobody has to read the icon.

| State | Mic look | Label (EN / HI) |
| --- | --- | --- |
| Resting | 72 px `--connect` blue circle, white mic glyph | Hold and speak / दबाकर बोलिए |
| Listening | Wider blue ring breathing around the circle (amber stays reserved for the guide) | Listening… / सुन रहा हूँ… |
| Heard | Back to resting | Heard: "…" / सुना: "…" (the recognised text, so mishearing is visible) |
| Error | Back to resting, label in `--ink-quiet` | One calm line from the copy deck; no red |
| Unavailable | Grey circle, 40% opacity, `aria-disabled` | Notice line below: voice not available here, type instead |

**Text input** (`#text-intent-input`)

- 56 px tall, 18 px text, full width of the panel minus the Go button.
- Placeholder: "Or type what you want to do" / "या लिखिए कि क्या करना है".
- Enter or the Go button (`#text-intent-submit`, "Go" / "चलिए") submits. Input clears after a match and stays filled after no match so the user can fix it.

**Language toggle** (`#lang-toggle`)

- Two-segment control, 48 px tall: "English" | "हिन्दी". Selected segment filled `--connect`, white text; the other outlined.
- Each segment is a button with `aria-pressed`. Each label is written in its own language so a Hindi reader can find it without reading English.

## System surfaces: banner, completion card, notices

Three surfaces sit outside the step loop. Each has one job and fixed wording.

**Practice-mode banner**

- Full width above the stage, 48 px, `--banner-bg` with `--banner-ink` 18 px text and a small info glyph.
- Text: "Practice mode — this is a demo app, nothing is sent." / "अभ्यास मोड — यह डेमो ऐप है, कुछ भी भेजा नहीं जाता।"
- Never dismissible.

**Completion card**

- Shown inside the phone, centred, over a 40% dimmed screen. 16 px radius, white, 24 px padding.
- A large amber star glyph, then the title 28 px semibold: "You did this yourself." / "आपने यह ख़ुद किया।"
- One line below naming the task: "You sent a photo to Priya." / "आपने प्रिया को फ़ोटो भेजी।" (one per flow; see copy deck).
- Buttons, 56 px: `#btn-repeat` "Do it again" / "फिर से करें" and `#btn-close-card` "Done" / "ठीक है". Do it again resets to the home screen and restarts the same flow.
- No confetti. The words carry the moment.

**Unmatched intent**

- Shown in the caption card: the plain message, then three 48 px chips with the flow titles. Tapping a chip starts that flow.

**Notices**

- One line under the mic, 18 px `--ink-quiet`, no icon, no colour. Wording in the copy deck. Replaced by the next notice, cleared on the next successful input.

## Accessibility requirements

These are pass/fail checks for the verification pass, not aspirations.

- [ ] No text under 18 px anywhere, inside or outside the phone, at the default text scale.
- [ ] Every interactive element at least 48 × 48 px, including the slider thumb's touch area and the replay button.
- [ ] Text contrast at least 4.5:1; the guide ring, arrow and icons at least 3:1 against what they sit on (the dark outline does this for amber).
- [ ] Nothing flashes more than three times a second. `prefers-reduced-motion` removes the glow cycle and arrow bob.
- [ ] Every spoken line is also visible as text. Speech is never the only channel.
- [ ] All controls reachable and usable by keyboard (Tab, Enter, Space, arrow keys on the slider) with a visible 3 px focus ring.
- [ ] Hindi strings carry `lang="hi"`, English `lang="en"`, so screen readers switch voice.
- [ ] `#guide-caption` has `aria-live="polite"`; `#guide-overlay` has `aria-hidden="true"`.
- [ ] Icon-only buttons have an `aria-label` in the current language.
- [ ] At text scale 1.45, every guided target is still visible without scrolling in a 360 × 740 frame.

## Copy deck: English and Hindi

Every UI string outside the flow data, keyed as it will appear in `i18n.js`. Step captions and route captions live in `BUILD_SPEC.md` (Flow data; Wrong-tap recovery) so there is one source for each string. Have a native speaker read the Hindi column aloud before filming.

| Key | English | Hindi |
| --- | --- | --- |
| `banner` | Practice mode — this is a demo app, nothing is sent. | अभ्यास मोड — यह डेमो ऐप है, कुछ भी भेजा नहीं जाता। |
| `idle.prompt` | What would you like to do on your phone? | आप फ़ोन पर क्या करना चाहते हैं? |
| `mic.rest` | Hold and speak | दबाकर बोलिए |
| `mic.listening` | Listening… | सुन रहा हूँ… |
| `mic.heard` | Heard: "{text}" | सुना: "{text}" |
| `input.placeholder` | Or type what you want to do | या लिखिए कि क्या करना है |
| `input.go` | Go | चलिए |
| `step.count` | Step {n} of {total} | चरण {n} / {total} |
| `replay` | Say it again | फिर से सुनाएं |
| `unmatched` | I can't teach that yet. I can show you how to send a photo, make a video call, or make the text bigger. | यह अभी मैं नहीं सिखा सकता। मैं फ़ोटो भेजना, वीडियो कॉल करना, या अक्षर बड़े करना सिखा सकता हूँ। |
| `done.title` | You did this yourself. | आपने यह ख़ुद किया। |
| `done.send-photo` | You sent a photo to Priya. | आपने प्रिया को फ़ोटो भेजी। |
| `done.video-call` | You started a video call with Priya. | आपने प्रिया को वीडियो कॉल किया। |
| `done.bigger-text` | Your text is bigger now, everywhere on the phone. | अब पूरे फ़ोन पर अक्षर बड़े हो गए हैं। |
| `done.repeat` | Do it again | फिर से करें |
| `done.close` | Done | ठीक है |
| `notice.unsupported` | Voice isn't available in this browser. Type what you want below. | इस ब्राउज़र में आवाज़ नहीं चलती। नीचे लिखकर बताइए। |
| `notice.no-speech` | I didn't hear anything. Try again, or type below. | कुछ सुनाई नहीं दिया। फिर से बोलिए, या नीचे लिखिए। |
| `notice.not-allowed` | The microphone is blocked. You can type instead. | माइक बंद है। आप लिखकर भी बता सकते हैं। |
| `notice.network` | Voice needs the internet. Typing works without it. | आवाज़ के लिए इंटरनेट चाहिए। लिखना बिना इंटरनेट के चलता है। |
| `aria.home` | Home | होम |
| `aria.back` | Back | पीछे |

The Hindi assistant voice is first person masculine (रहा, सकता). If you choose a female voice, change those two words in `mic.listening` and `unmatched`.