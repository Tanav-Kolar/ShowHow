// Asks the server whether Sarvam is available. Any failure (offline, no API) simply means "AI off".
import { state } from './router.js';

export async function checkHealth() {
  try {
    const r = await fetch('/api/health', { cache: 'no-store' });
    state.ai = r.ok && (await r.json()).ai === true;
  } catch {
    state.ai = false;
  }
  const chip = document.getElementById('ai-status');
  chip.textContent = state.ai ? 'AI: on (Sarvam)' : 'AI: off (offline mode)';
  chip.classList.toggle('on', state.ai);
}
