/**
 * Where each line of `before` is in `now`, undefined for one that is gone. It is no smallest difference: lines at both
 * ends, lines whose text is there once and their neighbours are found, which is enough to keep a place in a file.
 */
export function sameLines(
  before: readonly string[],
  now: readonly string[],
): readonly (number | undefined)[] {
  const places = new Array<number | undefined>(before.length).fill(undefined);
  const most = Math.min(before.length, now.length);
  let start = 0;
  while (start < most && before[start] === now[start]) places[start] = start++;
  const shift = now.length - before.length;
  let end = before.length;
  while (end > start && end + shift > start && before[end - 1] === now[end - 1 + shift]) {
    end--;
    places[end] = end + shift;
  }

  const taken = new Set<number>();
  const take = (line: number, place: number): void => {
    if (places[line] !== undefined || taken.has(place)) return;
    if (place < start || place >= end + shift || before[line] !== now[place]) return;
    places[line] = place;
    taken.add(place);
  };
  const others = onlyOnce(now, start, end + shift);
  for (const [text, line] of onlyOnce(before, start, end)) {
    const place = others.get(text);
    if (place !== undefined) take(line, place);
  }
  for (let line = start; line < end; line++) take(line, (places[line - 1] ?? NaN) + 1);
  for (let line = end - 1; line >= start; line--) take(line, (places[line + 1] ?? NaN) - 1);
  return places;
}

/** The lines from `from` to `to` whose text is there once, by the text. */
function onlyOnce(lines: readonly string[], from: number, to: number): Map<string, number> {
  const found = new Map<string, number>();
  const seen = new Set<string>();
  for (let line = from; line < to; line++) {
    const text = lines[line] ?? "";
    if (seen.has(text)) found.delete(text);
    else found.set(text, line);
    seen.add(text);
  }
  return found;
}
