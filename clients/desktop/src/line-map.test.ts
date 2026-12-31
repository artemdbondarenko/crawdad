import { describe, expect, it } from "vitest";
import { sameLines } from "./line-map";

const map = (before: string, now: string): (number | undefined)[] => [
  ...sameLines([...before], [...now]),
];
const gone = undefined;

describe("sameLines", () => {
  it.each([
    ["the same", "abc", "abc", [0, 1, 2]],
    ["lines added above", "abc", "xyabc", [2, 3, 4]],
    ["lines added below", "abc", "abcxy", [0, 1, 2]],
    ["lines added at both ends of what is read", "abcde", "axbcdye", [0, 2, 3, 4, 6]],
    ["lines removed", "abcde", "ade", [0, gone, gone, 1, 2]],
    ["everything new", "abc", "xyz", [gone, gone, gone]],
    ["nothing left", "abc", "", [gone, gone, gone]],
    ["nothing before", "", "abc", []],
    // The line that is there twice is found by its neighbours, from above and from below.
    ["lines that are there twice", "x-a-b-y", "1-a-b-2", [gone, 1, 2, 3, 4, 5, gone]],
    ["fewer lines of one text", "aaa", "aa", [0, 1, gone]],
    ["more lines of one text", "aa", "aaa", [0, 1]],
    ["a line there twice next to two others", "1UaaV2", "3UaV4", [gone, 1, 2, gone, 3, gone]],
    ["a line there twice with nothing beside it", "1a2a3", "4a5", [gone, gone, gone, gone, gone]],
    ["a part that moved", "1abc2def3", "9def8abc7", [gone, 5, 6, 7, gone, 1, 2, 3, gone]],
  ])("VIEW-7: finds each line after a change: %s", (_, before, now, places) => {
    expect(map(before, now)).toEqual(places);
  });

  it("VIEW-7: gives no line of the new content twice", () => {
    for (let seed = 1; seed < 200; seed++) {
      let state = seed;
      const text = (): string =>
        Array.from({ length: 12 }, () => {
          state = (state * 48271) % 2147483647;
          return "abcd"[state % 4];
        }).join("");
      const [before, now] = [text(), text()];
      const places = map(before, now);
      const found = places.filter((place) => place !== undefined);
      expect(new Set(found).size).toBe(found.length);
      places.forEach((place, line) => {
        if (place !== undefined) expect(now[place]).toBe(before[line]);
      });
    }
  });
});
