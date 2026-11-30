// Turns a Teach-mode recording into a lesson draft. No DOM and no AI: every step's screen, target, expectNext and
// descriptor come straight from what the family member did, and the captions are built from the descriptors.
import { templateCaption } from './descriptors.js';

// Narration that may contain something private: PIN, OTP, password, CVV, Aadhaar, or 4+ digits in a row.
export const SENSITIVE = /\b(pin|otp|password|cvv|aadhaar|aadhar)\b|पिन|ओटीपी|पासवर्ड|सीवीवी|आधार|\d{4,}/i;
export const DEFAULT_COMPLETION = { hi: 'आपने यह ख़ुद किया!', en: 'You did this yourself!' };

const pad = n => String(n).padStart(2, '0');
export function isoLocal(d) {   // 2026-11-30T12:00:00+05:30
  const off = -d.getTimezoneOffset(), a = Math.abs(off);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}` +
    `${off >= 0 ? '+' : '-'}${pad(Math.floor(a / 60))}:${pad(a % 60)}`;
}

// A tap becomes a step only if the screen changed before the next tap: a tap that did nothing (a decoy) is dropped.
// Narration said before tap i belongs to step i; narration after the last tap goes to the completion notes.
export function buildLesson(rec, now = new Date()) {
  const { events, narrationChunks = [] } = rec;
  const said = seq => narrationChunks.filter(c => c.beforeSeq === seq).map(c => c.text.trim()).filter(Boolean).join(' ');
  const steps = [];

  events.forEach((tap, i) => {
    if (tap.type !== 'tap') return;
    let next = null;
    for (let j = i + 1; j < events.length && events[j].type !== 'tap'; j++) {
      if (events[j].type === 'screen') { next = events[j]; break; }
    }
    if (!next || next.screen === tap.screen) return;
    steps.push({
      stepId: `s${steps.length + 1}`, screen: tap.screen, target: tap.target, label: tap.label ?? '', action: 'tap', expectNext: next.screen,
      descriptor: tap.descriptor,
      narration: { raw: said(tap.seq), clean: { hi: '', en: '' } },
      caption: { hi: templateCaption(tap.descriptor, 'hi', tap.label), en: templateCaption(tap.descriptor, 'en', tap.label) },
      captionSource: 'template'
    });
  });

  const notes = said(null);
  const flagged = steps.some(s => SENSITIVE.test(s.narration.raw)) || SENSITIVE.test(notes);
  const first = steps[0]?.expectNext ?? '';
  return {
    schema: 'showhow.lesson/2',
    lessonId: `recorded-${now.getTime().toString(36)}`,
    source: 'recorded', createdBy: 'family', createdAt: isoLocal(now),
    appId: first.includes('.') ? first.split('.')[0] : 'system',
    title: { hi: 'मेरा पाठ', en: 'My lesson' },
    triggers: [],
    startScreen: rec.appStart ?? 'home',
    steps,
    completion: { ...DEFAULT_COMPLETION },
    completionNotes: notes,
    flags: { sensitiveContentDetected: flagged }
  };
}

// A copy that is safe to store or export: narration that may hold something private is dropped, never kept.
export function scrub(lesson) {
  const copy = structuredClone(lesson);
  let flagged = false;
  for (const s of copy.steps) {
    if (SENSITIVE.test(s.narration?.raw ?? '')) { s.narration.raw = ''; flagged = true; }
  }
  if (SENSITIVE.test(copy.completionNotes ?? '')) { copy.completionNotes = ''; flagged = true; }
  copy.flags = { ...copy.flags, sensitiveContentDetected: flagged || !!copy.flags?.sensitiveContentDetected };
  return copy;
}
