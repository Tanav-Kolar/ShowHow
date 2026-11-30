// Recovery and routing. Breadth-first search over the screen graph; no DOM, so it can be tested with `node --test`.
// edges: [{ from, via, to }]. An edge from "*" is available on every screen (the home button).
export function route(edges, from, to) {
  if (from === to) return [];
  const out = node => [...edges.filter(e => e.from === node), ...edges.filter(e => e.from === '*')]
    .map(e => ({ from: node, via: e.via, to: e.to }));       // specific edges first, so they win a tie
  const seen = new Set([from]);
  const queue = [[from, []]];
  while (queue.length) {
    const [node, path] = queue.shift();
    for (const e of out(node)) {
      if (seen.has(e.to)) continue;
      const next = [...path, e];
      if (e.to === to) return next;
      seen.add(e.to);
      queue.push([e.to, next]);
    }
  }
  return null;       // unreachable from here
}
