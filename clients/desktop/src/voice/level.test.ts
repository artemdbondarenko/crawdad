import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { LEVELS_A_SECOND, Loudness } from "./level";
import { LevelGraph } from "./level-graph";

const RATE = 48_000;

/** A second of a tone at `amplitude`, in the pieces a browser gives. */
function* tone(amplitude: number): Generator<Float32Array> {
  for (let at = 0; at < RATE; at += 128) {
    yield Float32Array.from(
      { length: 128 },
      (_, i) => amplitude * Math.sin((2 * Math.PI * 200 * (at + i)) / RATE),
    );
  }
}

function levels(amplitude: number): number[] {
  const told: number[] = [];
  const loudness = new Loudness(RATE, (level) => told.push(level));
  for (const piece of tone(amplitude)) loudness.add(piece);
  return told;
}

describe("the loudness", () => {
  it("VOICE-15: is told 10 to 20 times a second", () => {
    expect(levels(0.1).length).toBeGreaterThanOrEqual(10);
    expect(levels(0.1).length).toBeLessThanOrEqual(20);
  });

  it("VOICE-15: is nothing in silence and a quiet room, clear in quiet speech, and never above 1", () => {
    expect(new Set(levels(0))).toEqual(new Set([0]));
    expect(Math.max(...levels(0.002))).toBe(0);
    // Quiet speech is about a hundredth of the full scale, usual speech a tenth.
    expect(Math.min(...levels(0.015))).toBeGreaterThan(0.2);
    expect(Math.min(...levels(0.1))).toBeGreaterThan(0.6);
    expect(Math.max(...levels(1))).toBe(1);
  });
});

describe("the graph", () => {
  let calm: boolean;
  let graph: LevelGraph;
  const heights = () =>
    [...graph.element.querySelectorAll("rect")].map((bar) => Number(bar.getAttribute("height")));

  beforeEach(() => {
    calm = false;
    vi.stubGlobal("matchMedia", () => ({ matches: calm }));
    graph = new LevelGraph(document);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("VOICE-15: is a flat line until something is heard, then runs to the left", () => {
    expect(new Set(heights())).toEqual(new Set([1]));

    graph.add(1);
    expect(heights().at(-1)).toBe(20);
    graph.add(0.5);
    expect(heights().slice(-2)).toEqual([20, 10]);
    for (let i = 0; i < 3 * LEVELS_A_SECOND; i++) graph.add(0);
    expect(new Set(heights())).toEqual(new Set([1]));
  });

  it("VOICE-15: forgets what was heard", () => {
    graph.add(1);
    graph.clear();
    expect(new Set(heights())).toEqual(new Set([1]));
  });

  it("VOICE-15: does not run for an owner who asked for less motion, and changes about twice a second", () => {
    calm = true;
    const pictures: string[] = [];
    for (let i = 0; i < LEVELS_A_SECOND; i++) {
      graph.add(i === 3 ? 0.8 : 0.4);
      const picture = heights().join();
      if (picture !== pictures.at(-1)) pictures.push(picture);
    }

    // Flat at first, then the loudest of each half a second.
    expect(pictures).toHaveLength(3);
    const high = pictures.map((picture) => picture.split(",").filter((h) => h === "10").length);
    expect(high).toEqual([0, 36, 18]);
  });

  it("VOICE-15, PAGE-5: a screen reader passes over it, and it has no style of its own", () => {
    graph.add(1);
    expect(graph.element.getAttribute("aria-hidden")).toBe("true");
    expect(graph.element.outerHTML).not.toContain("style");
  });
});
