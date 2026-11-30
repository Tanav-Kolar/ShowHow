// Voice commands while a lesson runs. No DOM here, so it can be tested. The same table lives in api/assist.py
// (tests/commands.test.mjs fails if the two drift apart). A clear command needs no model and no network.
export const PHRASES = {
  next: ['aage', 'next', 'ab kya', 'आगे', 'अब क्या'],
  repeat: ['dobara', 'phir se bolo', 'repeat', 'दोबारा', 'फिर से बोलो'],
  slower: ['dheere', 'slowly', 'धीरे'],
  pause: ['ruko', 'wait', 'रुको'],
  resume: ['chalo', 'continue', 'चलो'],
  stop: ['band karo', 'stop', 'बंद करो'],
  wrong_tap: ['galti ho gayi', 'galat dab gaya', 'गलती हो गई', 'गलत दब गया']
};

// whole words only ("next" is not "nextdoor"); \b does not work for Devanagari, so the edges are spelled out
const WORD = '[\\p{L}\\p{M}\\p{N}_]';
const TABLE = Object.entries(PHRASES)
  .flatMap(([intent, phrases]) => phrases.map(p => [new RegExp(`(?<!${WORD})${p.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?!${WORD})`, 'iu'), p.length, intent]))
  .sort((a, b) => b[1] - a[1]);   // longer phrases first, so "phir se bolo" is never read as something shorter

export const commandOf = text => TABLE.find(([re]) => re.test(text ?? ''))?.[2] ?? null;

// "slower": 0.15 off the speaking pace, never below 0.6
export const slowerPace = pace => Math.max(0.6, Math.round((pace - 0.15) * 100) / 100);
