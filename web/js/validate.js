// Boot-time check: the screen graph and every lesson must match the markup, so a typo is caught here
// and not as a highlight that silently points at nothing.
import { sections, sidOf } from './router.js';

const frame = document.getElementById('phone-frame');

export function validate(graph, lessons) {
  const bySid = new Map(sections().map(s => [sidOf(s), s]));
  const bySlug = new Map(sections().map(s => [s.dataset.screen, s]));
  const has = (sec, id) => !!(sec ?? frame).querySelector(`[data-sh-id="${id}"]`);
  const problems = [];

  for (const e of graph.edges) {
    const from = e.from === '*' ? null : bySid.get(e.from);
    if (e.from !== '*' && !from) problems.push(`edge from unknown screen "${e.from}"`);
    if (!bySid.has(e.to)) problems.push(`edge to unknown screen "${e.to}"`);
    if (e.from !== '*' && from && !has(from, e.via)) problems.push(`edge ${e.from} -> ${e.to}: no data-sh-id="${e.via}" on that screen`);
    const goto = from?.querySelector(`[data-sh-id="${e.via}"]`)?.dataset.goto;   // markup that navigates must agree with the graph
    if (goto && sidOf(bySlug.get(goto) ?? from) !== e.to) problems.push(`edge ${e.from} via ${e.via}: markup goes to "${goto}", graph says ${e.to}`);
  }

  for (const lesson of lessons) {
    for (const [i, s] of lesson.steps.entries()) {
      const sec = bySid.get(s.screen);
      const where = `${lesson.lessonId} step ${i + 1}`;
      if (!sec) { problems.push(`${where}: unknown screen "${s.screen}"`); continue; }
      if (!has(s.target === 'nav-home' ? null : sec, s.target)) problems.push(`${where}: no data-sh-id="${s.target}" on ${s.screen}`);
      if (!bySid.has(s.expectNext)) problems.push(`${where}: unknown expectNext "${s.expectNext}"`);
    }
  }

  if (problems.length) console.warn(`validator: ${problems.length} problem(s)`, problems);
  else console.info('validator: the screen graph and all lessons match the markup');
  return problems;
}
