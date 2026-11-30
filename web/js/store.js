// Everything the app remembers lives in this browser: the accessibility profile and family-made lessons.
// localStorage is wrapped because it can be missing or blocked (private windows, blocked site data).
const PROFILE_KEY = 'showhow.access', LESSONS_KEY = 'showhow.lessons';

export const DEFAULT_PROFILE = {
  schema: 'showhow.access/1', handsFreeHelp: true, forgivingTaps: true, tapZonePadding: 24,
  zoomToTarget: false, largeCaptions: false, highContrast: false, vibrateOnStep: true, speechPace: 1.0
};

function read(key, fallback) {
  try { return JSON.parse(localStorage.getItem(key)) ?? fallback; } catch { return fallback; }
}
function write(key, value) {
  try { localStorage.setItem(key, JSON.stringify(value)); return true; } catch { return false; }
}

export const profile = { ...DEFAULT_PROFILE, ...read(PROFILE_KEY, {}) };
export const saveProfile = () => write(PROFILE_KEY, profile);

export const loadRecorded = () => read(LESSONS_KEY, []);
export const saveRecorded = list => write(LESSONS_KEY, list);
