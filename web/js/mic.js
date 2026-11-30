// The mic buttons (#mic-button in phone and #companion-mic in prompt bar): press once, speak naturally,
// stream live words, then route through AI intent analysis. A second press ends capture early.
import { state } from './router.js';
import { t } from './i18n.js';
import { matchIntent } from './intent.js';
import { allLessons, submitIntent, setAiPill } from './lessons.js';
import { canRecord, startClip, closeMic } from './audio.js';
import { canListen, listenOnce } from './recognize.js';
import { apiStt } from './ai.js';
import { stopSpeaking } from './speech.js';
import { setIsland } from './phone.js';

const $ = id => document.getElementById(id);
const MAX_MS = 7000;
let stopNow = null;

const NOTICE = { unsupported: 'noVoice', 'no-speech': 'noSpeech', 'not-allowed': 'micBlocked', network: 'netVoice' };
export const notice = key => { $('notice').textContent = key ? t(NOTICE[key] ?? key) : ''; };

function setListening(on, liveText = '') {
  document.dispatchEvent(new CustomEvent('mic:hold', { detail: { on } }));
  $('mic-button')?.classList.toggle('listening', on);
  $('mic-button')?.setAttribute('aria-pressed', String(on));
  $('companion-mic')?.classList.toggle('listening', on);
  $('companion-mic')?.setAttribute('aria-pressed', String(on));
  const label = document.querySelector('.search-pill .mic-label');
  if (label) label.textContent = on ? (liveText || t('listening')) : t('micRest');
  if (on) {
    notice(null);
    setIsland('listening', state.lang === 'hi' ? 'सुन रहा हूँ' : 'Listening');
    setAiPill('listening', liveText ? (state.lang === 'hi' ? `सुना: "${liveText}"` : `Hearing: "${liveText}"`) : (state.lang === 'hi' ? 'बोलिए… मैं सुन रहा हूँ' : 'Speak your wish… I am listening'));
  } else {
    setIsland('idle');
  }
}

function handle(readings) {
  const text = readings[0]?.trim();
  if (!text) { notice('no-speech'); setAiPill('', ''); return; }
  const lessons = allLessons();
  const best = readings.find(r => matchIntent(r, lessons).lessonId) ?? text;
  $('notice').textContent = t('heard', { text: best });
  submitIntent(best).then(result => {
    if (result === 'started' || result === 'fixed') $('text-intent-input').value = '';
    else $('text-intent-input').value = best;
  });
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
    setAiPill('analyzing', state.lang === 'hi' ? 'आवाज़ समझ रहे हैं…' : 'Transcribing your voice…');
    const text = blob.size > 1500 ? await apiStt(blob, state.lang === 'hi' ? 'hi-IN' : 'en-IN') : null;
    if (text) handle([text]);
    else if (canListen) { notice('network'); setAiPill('', ''); }
    else { notice('no-speech'); setAiPill('', ''); }
  };
}

function listenWithBrowser() {
  setListening(true);
  const stop = listenOnce({
    onInterim: live => {
      $('text-intent-input').value = live;
      setListening(true, `"${live}"`);
    },
    onResult: handle,
    onEnd: problem => {
      stopNow = null;
      setListening(false);
      if (problem) {
        notice(problem);
        setAiPill('analyzing', t(NOTICE[problem] ?? problem));
      }
    }
  });
  stopNow = stop;
}

function press() {
  if (stopNow) { stopNow(); return; }
  if (state.teaching) { $('notice').textContent = t('teachOn'); return; }
  stopSpeaking();
  if (state.ai && canRecord) listenWithSarvam();
  else if (canListen) listenWithBrowser();
  else notice('unsupported');
}

export function initMic() {
  $('mic-button')?.addEventListener('click', press);
  $('companion-mic')?.addEventListener('click', press);
  document.addEventListener('langchange', () => {
    if (!stopNow) {
      const label = document.querySelector('.search-pill .mic-label');
      if (label) label.textContent = t('micRest');
    }
  });
  if (!canListen && !canRecord) {
    $('mic-button')?.setAttribute('aria-disabled', 'true');
    $('companion-mic')?.setAttribute('aria-disabled', 'true');
    notice('unsupported');
  }
}
