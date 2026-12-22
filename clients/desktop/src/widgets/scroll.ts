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

/** Closer to the end than this counts as at the end: zoom and fractions of a pixel leave a small rest. */
const AT_END_PX = 8;

/**
 * Remembers whether the owner is at the end of what scrolls (`UI-38`). Something that grows under the end, or a
 * window that gets lower, puts the end out of sight, but only scrolling up leaves it.
 */
export class EndOfScroll {
  /** Where the page was scrolled to when the owner was last at the end; undefined once they have left it. */
  private place: number | undefined;

  /** Whether the owner is at the end, or has not scrolled up since they were there. */
  isKept(scroller: Element): boolean {
    const { scrollTop, scrollHeight, clientHeight } = scroller;
    if (scrollHeight - clientHeight - scrollTop <= AT_END_PX) return true;
    return this.place !== undefined && scrollTop >= this.place - 1;
  }

  /** The owner no longer follows the end, until they are there again. */
  forget(): void {
    this.place = undefined;
  }

  /** Remembers the place once the content is drawn; `kept` is what `isKept` said before. */
  remember(scroller: Element, kept: boolean): void {
    this.place = kept ? scroller.scrollTop : undefined;
  }
}
