/**
 * Changing what the page shows without touching what stays the same: an element that leaves the page even for
 * a moment loses its selection, focus, scroll and open list, so what did not change is never taken off (`UI-49`).
 */

/** Makes `nodes` the children of `parent`, in this order. The children that are in place already are not moved. */
export function place(parent: Node, nodes: readonly Node[]): void {
  const wanted = new Set(nodes);
  for (const child of [...parent.childNodes]) {
    if (!wanted.has(child)) child.remove();
  }
  let next = parent.firstChild;
  for (const node of nodes) {
    if (node === next) next = next.nextSibling;
    else parent.insertBefore(node, next);
  }
}

/**
 * For each of the keys `after`, which of the keys `before` it was, or undefined when it is new. Keys may repeat, such
 * as those of equal texts. What was added at the start or at the end shifts nothing, and where it cannot be told
 * which of equal keys is which, none of them is taken for another.
 */
export function align(
  before: readonly string[],
  after: readonly string[],
): Array<number | undefined> {
  const was = new Array<number | undefined>(after.length).fill(undefined);
  const shorter = Math.min(before.length, after.length);
  let tail = 0;
  while (tail < shorter && before.at(-1 - tail) === after.at(-1 - tail)) {
    tail++;
    was[after.length - tail] = before.length - tail;
  }
  let head = 0;
  while (head < shorter - tail && before[head] === after[head]) {
    was[head] = head;
    head++;
  }
  const places = (keys: readonly string[]): Map<string, number | undefined> => {
    const found = new Map<string, number | undefined>();
    for (let index = head; index < keys.length - tail; index++) {
      const key = keys[index] ?? "";
      found.set(key, found.has(key) ? undefined : index);
    }
    return found;
  };
  const earlier = places(before);
  for (const [key, index] of places(after)) {
    if (index !== undefined) was[index] = earlier.get(key);
  }
  return was;
}

/** Whether two values of plain data are equal, however deep. */
export function same(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (typeof a !== "object" || typeof b !== "object" || a === null || b === null) return false;
  if (Array.isArray(a) !== Array.isArray(b)) return false;
  const keys = Object.keys(a);
  return (
    keys.length === Object.keys(b).length &&
    keys.every(
      (key) =>
        key in b && same((a as Record<string, unknown>)[key], (b as Record<string, unknown>)[key]),
    )
  );
}

/** Gives a text node its new text. Text that only grew is added to it, so what is selected in it stays selected. */
export function setText(node: Text, text: string): void {
  if (text === node.data) return;
  if (text.startsWith(node.data)) node.appendData(text.slice(node.data.length));
  else node.data = text;
}
