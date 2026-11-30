// Browser speech recognition, used when Sarvam is off: Teach narration and the mic button.
// Chrome sends this audio to Google's speech service, so it needs the network; typed input never does.
import { state } from './router.js';

const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
export const canListen = !!SR;

const tag = () => (state.lang === 'hi' ? 'hi-IN' : 'en-IN');
const problem = e => (e === 'network' ? 'network' : e === 'no-speech' ? 'no-speech' : 'not-allowed');

// Keeps listening, restarting when the browser ends a session, until the returned stop() is called.
// onText receives each final phrase; onProblem receives 'unsupported' | 'not-allowed' | 'network'.
export function listen({ onText, onProblem }) {
  if (!SR) { onProblem?.('unsupported'); return () => {}; }
  let on = true, rec = null;
  const start = () => {
    rec = new SR();
    rec.lang = tag();
    rec.continuous = true;
    rec.interimResults = false;
    rec.onresult = e => {
      for (let i = e.resultIndex; i < e.results.length; i++) if (e.results[i].isFinal) onText(e.results[i][0].transcript);
    };
    rec.onerror = e => {
      if (['not-allowed', 'service-not-allowed', 'network'].includes(e.error)) { on = false; onProblem?.(problem(e.error)); }
    };
    rec.onend = () => { if (on) { try { start(); } catch { on = false; } } };
    rec.start();
  };
  try { start(); } catch { on = false; onProblem?.('unsupported'); }
  return () => { on = false; try { rec?.stop(); } catch { /* already stopped */ } };
}

// One request: listens until the person stops talking, then calls onResult with up to three readings of what was said
// (the first is the likeliest). onEnd always fires once, with a problem name or null.
export function listenOnce({ onResult, onEnd }) {
  if (!SR) { onEnd('unsupported'); return () => {}; }
  const rec = new SR();
  let heard = false, bad = null;
  rec.lang = tag();
  rec.continuous = false;
  rec.interimResults = false;
  rec.maxAlternatives = 3;
  rec.onresult = e => { heard = true; onResult([...e.results[0]].map(a => a.transcript)); };
  rec.onerror = e => { bad = problem(e.error); };
  rec.onend = () => onEnd(heard ? null : bad ?? 'no-speech');
  try { rec.start(); } catch { onEnd('unsupported'); }
  return () => { try { rec.stop(); } catch { /* already stopped */ } };
}
