// Browser speech recognition, used to hear the narration in Teach mode (later also the mic button and hands-free help).
// Chrome sends this audio to Google's speech service, so it needs the network; typed input never does.
import { state } from './router.js';

const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
export const canListen = !!SR;

// Keeps listening, restarting when the browser ends a session, until the returned stop() is called.
// onText receives each final phrase; onProblem receives 'unsupported' | 'not-allowed' | 'network'.
export function listen({ onText, onProblem }) {
  if (!SR) { onProblem?.('unsupported'); return () => {}; }
  let on = true, rec = null;
  const start = () => {
    rec = new SR();
    rec.lang = state.lang === 'hi' ? 'hi-IN' : 'en-IN';
    rec.continuous = true;
    rec.interimResults = false;
    rec.onresult = e => {
      for (let i = e.resultIndex; i < e.results.length; i++) if (e.results[i].isFinal) onText(e.results[i][0].transcript);
    };
    rec.onerror = e => {
      if (['not-allowed', 'service-not-allowed', 'network'].includes(e.error)) { on = false; onProblem?.(e.error === 'network' ? 'network' : 'not-allowed'); }
    };
    rec.onend = () => { if (on) { try { start(); } catch { on = false; } } };
    rec.start();
  };
  try { start(); } catch { on = false; onProblem?.('unsupported'); }
  return () => { on = false; try { rec?.stop(); } catch { /* already stopped */ } };
}
