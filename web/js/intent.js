// Offline intent matching: normalise the words, then score overlap against every lesson trigger.
// No DOM in here, so it can be tested with `node --test` and reused in the browser.
const GROUPS = {
  photo: ['photo', 'photos', 'foto', 'pic', 'pics', 'picture', 'pictures', 'image', 'tasveer', 'tasvir', 'तस्वीर', 'फोटो', 'चित्र'],
  send: ['send', 'share', 'bhej', 'bhejna', 'bhejni', 'bhejo', 'bhejiye', 'bhejte', 'bhejta', 'bhejti', 'भेज', 'भेजना', 'भेजनी', 'भेजो', 'भेजते'],
  video: ['video', 'वीडियो', 'विडियो'],
  call: ['call', 'कॉल', 'फोन'],
  medicine: ['medicine', 'medicines', 'dawai', 'dawa', 'dava', 'goli', 'tablet', 'दवाई', 'दवा', 'गोली'],
  alarm: ['alarm', 'अलार्म', 'reminder', 'remind', 'रिमाइंडर', 'रिमाइंड', 'yaad', 'याद', 'dilana', 'dilane', 'dilao', 'dilata', 'दिलाना', 'दिलाने', 'दिलाओ'],
  priya: ['beti', 'बेटी', 'priya', 'प्रिया', 'daughter']
};
const CANON = new Map(Object.entries(GROUPS).flatMap(([canon, words]) => words.map(w => [strip(w), canon])));

const STOP = new Set(('karna karni karne hai hain ko ka ki ke se mein me ek a an the to for my mujhe mujhko chahiye wala wali wale lagana lagani ' +
  'lagane lagao set make please can i want how kaise kya me sikhao करना करनी है को का की के से में एक मुझे चाहिए वाला वाली लगाना लगानी लगाने लगाओ सिखाओ').split(' ').map(strip));

// lowercase, drop the nukta (so फ़ोटो and फोटो match), keep letters and Devanagari marks, drop the rest
function strip(text) {
  return text.toLowerCase().normalize('NFD').replace(/़/g, '').normalize('NFC');
}

export function normalise(text) {
  return strip(text)
    .replace(/[^\p{L}\p{M}\p{N}\s]/gu, ' ')
    .split(/\s+/)
    .filter(w => w && !STOP.has(w))
    .map(w => CANON.get(w) ?? w);
}

// Dice overlap between the request and one trigger: 1 is identical, 0 shares nothing
function dice(a, b) {
  if (!a.size || !b.size) return 0;
  let hit = 0;
  for (const w of a) if (b.has(w)) hit++;
  return (2 * hit) / (a.size + b.size);
}

export const THRESHOLD = 0.4, MARGIN = 0.1;

// lessons: [{ lessonId, triggers: [{ text, lang }] }]. Returns { lessonId, score } for a clear winner,
// or { lessonId: null, clarify: [top two lessonIds] } when nothing is close enough or two lessons tie.
export function matchIntent(text, lessons) {
  const words = new Set(normalise(text));
  const ranked = lessons
    .map(l => ({
      lessonId: l.lessonId, recorded: l.source === 'recorded',
      score: Math.max(0, ...l.triggers.map(t => dice(words, new Set(normalise(t.text)))))
    }))
    .sort((a, b) => b.score - a.score || b.recorded - a.recorded);   // on a tie the family's own lesson comes first
  const [best, next] = ranked;
  // a clear winner, or a family-made lesson that ties with a preset (their version should win)
  const clear = best && (best.score - (next?.score ?? 0) >= MARGIN || (best.recorded && !next?.recorded));
  if (best && best.score >= THRESHOLD && clear) return { lessonId: best.lessonId, score: best.score };
  return { lessonId: null, clarify: ranked.slice(0, 2).map(r => r.lessonId) };
}
