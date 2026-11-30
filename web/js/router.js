// Screen router. One section visible at a time; navigation is declared in markup (data-goto, data-back).
export const state = {
  screen: 'home', sid: 'home', app: 'system', history: [],
  lang: navigator.language.startsWith('hi') ? 'hi' : 'en',
  textScale: 1,        // set by the Display slider, applied as --text-scale on #phone-frame
  sentPhoto: null,     // which gallery photo was chosen, for preview and chat-sent
  alarm: { time: '8:00 AM', repeat: 'Every day', label: 'Medicine' },
  alarms: [],          // saved alarms (memory only)
  ai: false,           // set from /api/health
  teaching: false      // true while Teach mode is on
};

const frame = document.getElementById('phone-frame');
const find = id => frame.querySelector(`[data-screen="${id}"]`);

// Lessons and the screen graph name screens "app.screen" ("home" stays "home").
export const sidOf = el => (el.dataset.app === 'system' ? el.dataset.screen : `${el.dataset.app}.${el.dataset.screen}`);
export const sections = () => [...frame.querySelectorAll('[data-screen]')];
export const activeSection = () => find(state.screen);

export function show(id, direction = 'forward') {
  const next = find(id);
  if (!next || id === state.screen) { if (!next) console.warn('router: no screen', id); return; }
  const prev = state.screen;
  const apply = () => {
    find(prev).hidden = true;
    next.hidden = false;
    state.screen = id;
    state.sid = sidOf(next);
    state.app = next.dataset.app;
    document.dispatchEvent(new CustomEvent('screenshow', { detail: { screen: id, prev } }));
    requestAnimationFrame(() => {
      if (state.screen === id) {
        document.dispatchEvent(new CustomEvent('screenchange', { detail: { screen: id, sid: state.sid, app: state.app, prev } }));
      }
    });
  };

  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  if (document.startViewTransition && !reduce) {
    document.startViewTransition({ update: apply, types: [direction] });
  } else {
    apply();
  }
}

// Forward moves push the screen we leave; moving to a screen already in history counts as a return.
export function go(id) {
  if (id === state.screen) return;
  let dir = 'forward';
  if (id === 'home') {
    state.history = [];
    dir = 'backward';
  } else {
    const i = state.history.lastIndexOf(id);
    if (i >= 0) {
      state.history.length = i;
      dir = 'backward';
    } else {
      state.history.push(state.screen);
    }
  }
  show(id, dir);
}

export function back() {
  const id = state.history.pop() || 'home';
  show(id, 'backward');
}

frame.addEventListener('click', e => {
  const t = e.target;
  if (t.closest('#btn-home')) return go('home');
  const g = t.closest('[data-goto]');
  if (g) return go(g.dataset.goto);
  if (t.closest('[data-back]')) back();
});
