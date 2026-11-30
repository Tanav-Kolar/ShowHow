// The mic button: press once, say what you want, and it is handled exactly like typed text.
// With AI on, Sarvam hears a short clip; otherwise the browser's own recogniser does. A second press ends it early.
import { state } from './router.js';
import { t } from './i18n.js';
import { matchIntent } from './intent.js';
import { allLessons, submitIntent } from './lessons.js';
import { canRecord, startClip, closeMic } from './audio.js';
import { canListen, listenOnce } from './recognize.js';
import { apiStt } from './ai.js';
import { stopSpeaking } from './speech.js';

const $ = id => document.getElementById(id);
const MAX_MS = 7000;              // a request is a sentence, not a story
let stopNow = null;               // set while listening

const NOTICE = { unsupported: 'noVoice', 'no-speech': 'noSpeech', 'not-allowed': 'micBlocked', network: 'netVoice' };
export const notice = key => { $('notice').textContent = key ? t(NOTICE[key] ?? key) : ''; };

function setListening(on) {
  document.dispatchEvent(new CustomEvent('mic:hold', { detail: { on } }));   // hands-free help steps aside for a button request
  const btn = $('mic-button');
  btn.classList.toggle('listening', on);
  btn.setAttribute('aria-pressed', String(on));
  const label = document.querySelector('.search-pill .mic-label');
  label.textContent = on ? t('listening') : 'Madad bulao / Call for help';
  if (on) notice(null);
}

// Whatever was heard goes down the same path as typed text.
function handle(readings) {
  const text = readings[0]?.trim();
  if (!text) { notice('no-speech'); return; }
  const lessons = allLessons();
  const best = readings.find(r => matchIntent(r, lessons).lessonId) ?? text;   // of the likely readings, prefer one that means something
  $('notice').textContent = t('heard', { text: best });
  submitIntent(best).then(result => { if (result === 'started' || result === 'fixed') $('text-intent-input').value = ''; else $('text-intent-input').value = best; });
}

async function listenWithSarvam() {
  let clip;
  try { clip = await startClip(); } catch { notice('not-allowed'); return; }
  setListening(true);
  const timer = setTimeout(() => stopNow?.(), MAX_MS);
  stopNow = async () => {
    stopNow = null;
    clearTimeout(timer);
    setListening(false);
    const blob = await clip.stop();
    closeMic();
    const text = blob.size > 1500 ? await apiStt(blob, state.lang === 'hi' ? 'hi-IN' : 'en-IN') : null;
    if (text) handle([text]);
    else if (canListen) notice('network');       // Sarvam could not be reached: say so, typing still works
    else notice('no-speech');
  };
}

function listenWithBrowser() {
  setListening(true);
  const stop = listenOnce({
    onResult: handle,
    onEnd: problem => { stopNow = null; setListening(false); if (problem) notice(problem); }
  });
  stopNow = stop;
}

function press() {
  if (stopNow) { stopNow(); return; }
  if (state.teaching) { $('notice').textContent = t('teachOn'); return; }
  stopSpeaking();                 // never listen to our own voice
  if (state.ai && canRecord) listenWithSarvam();
  else if (canListen) listenWithBrowser();
  else notice('unsupported');
}

export function initMic() {
  $('mic-button').addEventListener('click', press);
  if (!canListen && !canRecord) {
    $('mic-button').setAttribute('aria-disabled', 'true');
    notice('unsupported');
  }
}
