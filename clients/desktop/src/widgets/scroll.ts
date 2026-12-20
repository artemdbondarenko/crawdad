/**
 * What scrolls when `element` is scrolled: the nearest element around it that the layout lets scroll, or the page.
 * A widget does not know where the layout puts it.
 */
export function scrollerOf(element: Element): Element {
  const doc = element.ownerDocument;
  return scrollersOf(element)[0] ?? doc.documentElement;
}

/** Everything that scrolls `element`, from the nearest one to the page. */
export function scrollersOf(element: Element): Element[] {
  const doc = element.ownerDocument;
  const view = doc.defaultView;
  const scrollers: Element[] = [];
  for (let around = element.parentElement; around && view; around = around.parentElement) {
    if (around === doc.body) break;
    if (/^(auto|scroll)$/.test(view.getComputedStyle(around).overflowY)) scrollers.push(around);
  }
  scrollers.push(doc.scrollingElement ?? doc.documentElement);
  return scrollers;
}
