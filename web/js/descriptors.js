// Descriptors say where something is and what it looks like, for template captions.
// Everything here is plain functions except describe(), which reads the page.
export const REGIONS = ['top-left', 'top', 'top-right', 'left', 'centre', 'right', 'bottom-left', 'bottom', 'bottom-right'];

export const WORDS = {
  region: {
    en: ['Top left', 'Top', 'Top right', 'Left', 'Centre', 'Right', 'Bottom left', 'Bottom', 'Bottom right'],
    hi: ['ऊपर बाईं तरफ़', 'ऊपर', 'ऊपर दाईं तरफ़', 'बाईं तरफ़', 'बीच में', 'दाईं तरफ़', 'नीचे बाईं तरफ़', 'नीचे', 'नीचे दाईं तरफ़']
  },
  colour: {
    en: { blue: 'blue', green: 'green', red: 'red', orange: 'orange', yellow: 'yellow', purple: 'purple', grey: 'grey', white: 'white', black: 'black' },
    hi: { blue: 'नीले', green: 'हरे', red: 'लाल', orange: 'नारंगी', yellow: 'पीले', purple: 'बैंगनी', grey: 'स्लेटी', white: 'सफ़ेद', black: 'काले' }
  },
  icon: {
    en: {
      chat: 'chat icon', clock: 'clock', camera: 'camera', gear: 'gear', calculator: 'calculator', 'map-pin': 'map pin', pencil: 'pencil',
      sun: 'sun', folder: 'folder', handset: 'phone', globe: 'globe', image: 'picture', music: 'music note', contact: 'name',
      back: 'back arrow', 'video-camera': 'video camera', paperclip: 'paperclip', mic: 'microphone', photo: 'picture',
      'send-arrow': 'send arrow', 'end-call': 'end-call button', speaker: 'speaker', wifi: 'Wi-Fi sign', battery: 'battery',
      bluetooth: 'Bluetooth sign', torch: 'torch', rotate: 'rotate sign', plus: 'plus', check: 'tick', home: 'home line'
    },
    hi: {
      chat: 'चैट का निशान', clock: 'घड़ी', camera: 'कैमरा', gear: 'पहिया', calculator: 'कैलकुलेटर', 'map-pin': 'नक़्शे का निशान', pencil: 'पेंसिल',
      sun: 'सूरज', folder: 'फ़ोल्डर', handset: 'फ़ोन', globe: 'दुनिया का निशान', image: 'तस्वीर', music: 'गाने का निशान', contact: 'नाम',
      back: 'पीछे का तीर', 'video-camera': 'वीडियो कैमरा', paperclip: 'क्लिप', mic: 'माइक', photo: 'तस्वीर',
      'send-arrow': 'भेजने का तीर', 'end-call': 'कॉल ख़त्म करने का बटन', speaker: 'आवाज़ का निशान', wifi: 'वाई-फ़ाई का निशान', battery: 'बैटरी',
      bluetooth: 'ब्लूटूथ का निशान', torch: 'टॉर्च', rotate: 'घुमाने का निशान', plus: 'प्लस', check: 'सही का निशान', home: 'होम की पट्टी'
    }
  }
};
const NAMED = new Set(['contact', 'photo']);   // icons where the visible name helps ("Priya", "Photo 2")

export function regionOf(cx, cy, box) {
  const col = Math.min(2, Math.max(0, Math.floor(((cx - box.left) / box.width) * 3)));
  const row = Math.min(2, Math.max(0, Math.floor(((cy - box.top) / box.height) * 3)));
  return REGIONS[row * 3 + col];
}

// Snap an rgb colour to the nearest of: blue, green, red, orange, yellow, purple, grey, white, black.
export function snapColour([r, g, b]) {
  const [R, G, B] = [r, g, b].map(v => v / 255);
  const max = Math.max(R, G, B), min = Math.min(R, G, B), l = (max + min) / 2, d = max - min;
  const s = d === 0 ? 0 : d / (1 - Math.abs(2 * l - 1));
  if (l < 0.14) return 'black';
  if (s < 0.18) return l < 0.2 ? 'black' : l > 0.82 ? 'white' : 'grey';
  let h = max === R ? ((G - B) / d) % 6 : max === G ? (B - R) / d + 2 : (R - G) / d + 4;
  h = (h * 60 + 360) % 360;
  if (h < 15 || h >= 345) return 'red';
  if (h < 45) return 'orange';
  if (h < 70) return 'yellow';
  if (h < 170) return 'green';
  if (h < 260) return 'blue';
  return 'purple';
}

export function templateCaption(d, lang, label = '') {
  const region = WORDS.region[lang][REGIONS.indexOf(d.region)] ?? '';
  const colour = WORDS.colour[lang][d.colour] ?? '';
  const icon = WORDS.icon[lang][d.icon] ?? '';
  const named = label && (NAMED.has(d.icon) || !icon) ? ` "${label}"` : '';
  const thing = `${icon}${named}`.trim();
  return lang === 'hi' ? `${region}, ${colour} ${thing} पर दबाइए` : `${region}, tap the ${colour} ${thing}`;
}

const parseRgb = css => {
  const m = /rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/.exec(css);
  return m ? [+m[1], +m[2], +m[3], m[4] === undefined ? 1 : +m[4]] : null;
};

// Browser only: where the element sits in the phone, and its colour (background, or icon colour if transparent).
export function describe(el) {
  const frame = document.getElementById('phone-frame').getBoundingClientRect();
  const r = el.getBoundingClientRect();
  const src = el.querySelector('.tile') ?? el;
  const bg = parseRgb(getComputedStyle(src).backgroundColor);
  const rgb = bg && bg[3] > 0 ? bg : parseRgb(getComputedStyle(el).color) ?? [0, 0, 0];
  return { region: regionOf(r.left + r.width / 2, r.top + r.height / 2, frame), colour: snapColour(rgb), icon: el.dataset.shIcon ?? '' };
}
