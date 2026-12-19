/**
 * What scrolls when `element` is scrolled: the nearest element around it that the layout lets scroll, or the page.
 * A widget does not know where the layout puts it.
 */
export function scrollerOf(element: Element): Element {
  const doc = element.ownerDocument;
  const view = doc.defaultView;
  for (let around = element.parentElement; around && view; around = around.parentElement) {
    if (around === doc.body) break;
    if (/^(auto|scroll)$/.test(view.getComputedStyle(around).overflowY)) return around;
  }
  return doc.scrollingElement ?? doc.documentElement;
}
