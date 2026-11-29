// Screen router. One section visible at a time; navigation is declared in markup (data-goto, data-back).
export const state = {
  screen: 'home', app: 'system', history: [],
  lang: navigator.language.startsWith('hi') ? 'hi' : 'en',
  textScale: 1,        // set by the Display slider, applied as --text-scale on #phone-frame
  sentPhoto: null,     // which gallery photo was chosen, for preview and chat-sent
  flow: null           // { id } while a flow is active
};

const frame = document.getElementById('phone-frame');
const find = id => frame.querySelector(`[data-screen="${id}"]`);

export function show(id) {
  const next = find(id);
  if (!next) { console.warn('router: no screen', id); return; }
  const prev = state.screen;
  find(prev).hidden = true;
  next.hidden = false;
  state.screen = id;
  state.app = next.dataset.app;
  document.dispatchEvent(new CustomEvent('screenshow', { detail: { screen: id, prev } }));   // sync: apps fill content
  // wait one frame so layout is final before anything measures
  requestAnimationFrame(() => {
    if (state.screen === id) {
      document.dispatchEvent(new CustomEvent('screenchange', { detail: { screen: id, app: state.app, prev } }));
    }
  });
}

// Forward moves push the screen we leave; moving to a screen already in history counts as a return.
export function go(id) {
  if (id === state.screen) return;
  if (id === 'home') state.history = [];
  else {
    const i = state.history.lastIndexOf(id);
    if (i >= 0) state.history.length = i;
    else state.history.push(state.screen);
  }
  show(id);
}

export function back() {
  const id = state.history.pop() || 'home';
  show(id);
}

frame.addEventListener('click', e => {
  const t = e.target;
  if (t.closest('#btn-home')) return go('home');
  const g = t.closest('[data-goto]');
  if (g) return go(g.dataset.goto);
  if (t.closest('[data-back]')) back();
});
