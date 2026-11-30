// Hands-free help: from the moment a lesson starts until it completes or stops, the microphone stays open and
// spoken commands drive the guide. It listens only while the guide is silent, so it never hears itself.
// ponytail: hears with the browser's recogniser even when Sarvam is on (Sarvam only reads short clips); add chunked
// Sarvam listening if Chrome's recogniser proves poor for Hindi.
import { listen, canListen } from './recognize.js';
import { profile, saveProfile } from './store.js';
import { state } from './router.js';
import { isGuiding, repeat, pause, resume, stopLesson, recover, stepInfo, notify } from './engine.js';
import { pinGuard } from './lessons.js';
import { apiAssist } from './ai.js';
import { commandOf, slowerPace } from './commands.js';
import { L, t } from './i18n.js';
import { notice } from './mic.js';

const $ = id => document.getElementById(id);
let stopListening = null, speaking = false, held = false, blocked = false, timer = 0;

function run(intent) {
  if (intent === 'next' || intent === 'repeat') repeat();        // "next" re-reads the step: it never skips one
  else if (intent === 'slower') {
    profile.speechPace = slowerPace(profile.speechPace);
    saveProfile();
    document.dispatchEvent(new CustomEvent('profilechange'));
    repeat();
  }
  else if (intent === 'pause') pause();
  else if (intent === 'resume') resume();
  else if (intent === 'stop') { stopLesson(); notify(t('stopped')); }
  else if (intent === 'wrong_tap') recover();
}

async function onText(raw) {
  const text = raw.trim();
  if (!text || !isGuiding()) return;
  notice(null);
  $('notice').textContent = t('heard', { text });
  if (pinGuard(text)) return;
  const command = commandOf(text);
  if (command) return run(command);
  if (!state.ai) return;                                         // not a command, and no model to ask: let it pass
  const { caption, descriptor } = stepInfo();
  const answer = await apiAssist(text, caption, descriptor);
  if (!answer || !isGuiding()) return;
  if (answer.intent === 'explain') { const line = L(answer.reply); if (line) notify(line); }   // words only
  else run(answer.intent);                                       // anything else the model sends is ignored
}

function onProblem(problem) {
  stopListening = null;
  blocked = true;                                                // do not nag again until the next lesson
  $('handsfree-indicator').hidden = true;
  notice(problem);
}

function sync() {
  clearTimeout(timer);
  const on = profile.handsFreeHelp && isGuiding() && !speaking && !held && !blocked;
  if (on && !stopListening) { stopListening = listen({ onText, onProblem }); $('handsfree-indicator').hidden = false; }
  else if (!on && stopListening) { stopListening(); stopListening = null; $('handsfree-indicator').hidden = true; }
}

export function initHandsFree() {
  document.addEventListener('lesson:start', () => {
    blocked = false;
    if (profile.handsFreeHelp && !canListen) { blocked = true; notice('unsupported'); }
    sync();
  });
  document.addEventListener('lesson:end', sync);
  document.addEventListener('profilechange', sync);
  document.addEventListener('speaking', e => {
    speaking = e.detail.on;
    if (speaking) sync();
    else timer = setTimeout(sync, 400);                          // let the last echo of the voice die away
  });
  document.addEventListener('mic:hold', e => { held = e.detail.on; sync(); });
}
