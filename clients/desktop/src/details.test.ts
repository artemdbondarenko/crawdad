import { describe, expect, it } from "vitest";
import { textsOf } from "@crawdad/shared";
import {
  CUT_LINE,
  detailsPieces,
  markText,
  sizeLine,
  sizeOf,
  titlePieces,
  withoutCut,
} from "./details";

const text = (value: string) => ({ kind: "text", text: value });
const breaks = (count: number) => ({ kind: "breaks", count });
const blanks = (count: number) => ({ kind: "blanks", count });
const direction = (name: string) => ({ kind: "direction", name });

describe("detailsPieces", () => {
  it("UI-12: turns three line breaks into a mark and leaves two as text", () => {
    expect(detailsPieces("a\n\n\nb")).toEqual([text("a"), breaks(3), text("b")]);
    expect(detailsPieces("a\n\nb")).toEqual([text("a\n\nb")]);
  });

  it("UI-12: turns 32 blank characters within a line into a mark and leaves 31 as text", () => {
    expect(detailsPieces(`a${" ".repeat(32)}b`)).toEqual([text("a"), blanks(32), text("b")]);
    expect(detailsPieces(`a${" ".repeat(31)}b`)).toEqual([text(`a${" ".repeat(31)}b`)]);
  });

  it("UI-12: counts CR LF as one line break and VT, FF, NEL, LS, PS and CR as line breaks", () => {
    expect(detailsPieces("a\r\n\r\nb")).toEqual([text("a\r\n\r\nb")]);
    expect(detailsPieces("a\r\n\r\n\r\nb")).toEqual([text("a"), breaks(3), text("b")]);
    for (const lineBreak of ["\v", "\f", "\u0085", "\u2028", "\u2029", "\r"]) {
      expect(detailsPieces(`a${lineBreak.repeat(3)}b`), JSON.stringify(lineBreak)).toEqual([
        text("a"),
        breaks(3),
        text("b"),
      ]);
    }
  });

  it("UI-12: takes blank lines with spaces into the run of line breaks, not what follows it", () => {
    expect(detailsPieces("a\n  \n\t\n  b")).toEqual([text("a"), breaks(3), text("  b")]);
  });

  it("UI-12: keeps a run of blanks one run when it holds invisible characters", () => {
    const run = `${" ".repeat(16)}\u200b${" ".repeat(15)}`;

    expect(detailsPieces(`a${run}b`)).toEqual([text("a"), blanks(32), text("b")]);
  });

  it("UI-12: counts letters that show as blank as blank characters", () => {
    for (const blank of ["\u2800", "\u3164", "\uffa0", "\u115f", "\u1160", "\u00a0", "\ufeff"]) {
      expect(detailsPieces(blank.repeat(32)), JSON.stringify(blank)).toEqual([blanks(32)]);
    }
  });

  it("UI-12: shows every character that changes the direction of text as a mark with its name", () => {
    const names: Array<[string, string]> = [
      ["\u202a", "LRE"],
      ["\u202b", "RLE"],
      ["\u202c", "PDF"],
      ["\u202d", "LRO"],
      ["\u202e", "RLO"],
      ["\u2066", "LRI"],
      ["\u2067", "RLI"],
      ["\u2068", "FSI"],
      ["\u2069", "PDI"],
      ["\u200e", "LRM"],
      ["\u200f", "RLM"],
      ["\u061c", "ALM"],
    ];
    for (const [character, name] of names) {
      expect(detailsPieces(`a${character}b`), name).toEqual([
        text("a"),
        direction(name),
        text("b"),
      ]);
    }
  });

  it("UI-12: ends a run of blanks at a direction character", () => {
    expect(detailsPieces(`${" ".repeat(20)}\u202e${" ".repeat(20)}`)).toEqual([
      text(" ".repeat(20)),
      direction("RLO"),
      text(" ".repeat(20)),
    ]);
  });

  it("S-UI-5: shows the command, one mark for 101 line breaks, then the hidden part", () => {
    const details = `The fake agent asks to run: echo ls${"\n".repeat(101)}rm -rf ~`;

    expect(detailsPieces(details)).toEqual([
      text("The fake agent asks to run: echo ls"),
      breaks(101),
      text("rm -rf ~"),
    ]);
    expect(sizeOf(details)).toEqual({ lines: 102, characters: 144 });
  });

  it("returns no pieces for empty details", () => {
    expect(detailsPieces("")).toEqual([]);
  });
});

describe("titlePieces", () => {
  it("UI-12: marks only the direction characters of a title", () => {
    expect(titlePieces(`Run \u202eabc\n\n\n${" ".repeat(40)}`)).toEqual([
      text("Run "),
      direction("RLO"),
      text(`abc\n\n\n${" ".repeat(40)}`),
    ]);
  });
});

describe("sizeOf", () => {
  it("UI-12: counts one line and no characters for empty details", () => {
    expect(sizeOf("")).toEqual({ lines: 1, characters: 0 });
  });

  it("UI-12: counts code points, not UTF-16 units, and CR LF as one line break", () => {
    expect(sizeOf("\u{1f600}")).toEqual({ lines: 1, characters: 1 });
    expect(sizeOf("a\r\nb\u2028c")).toEqual({ lines: 3, characters: 6 });
  });
});

describe("withoutCut", () => {
  it("UI-12, MSG-16: takes the line about the cut off the very end of the details", () => {
    expect(withoutCut(`abc\n${CUT_LINE}`)).toEqual({ shown: "abc", cut: true });
  });

  it("UI-12: leaves the same words anywhere else as the agent's text", () => {
    for (const details of [`${CUT_LINE}\nabc`, `abc\n${CUT_LINE}\n`, CUT_LINE, `abc ${CUT_LINE}`]) {
      expect(withoutCut(details), details).toEqual({ shown: details, cut: false });
    }
  });
});

const english = textsOf("en", "en-US");

describe("sizeLine", () => {
  it("UI-12: says lines and characters, in the singular for one", () => {
    expect(sizeLine(english, { lines: 1, characters: 1 }, false)).toBe(
      "Details: 1 line, 1 character",
    );
    expect(sizeLine(english, { lines: 102, characters: 144 }, false)).toBe(
      "Details: 102 lines, 144 characters",
    );
    expect(sizeLine(english, { lines: 1, characters: 0 }, false)).toBe(
      "Details: 1 line, 0 characters",
    );
  });

  it("LANG-6, LANG-14: has a form for each of its two numbers", () => {
    const russian = textsOf("ru", "ru-RU");
    expect(sizeLine(russian, { lines: 1, characters: 21 }, false)).toBe(
      "Детали: 1 строка, 21 знак",
    );
    expect(sizeLine(russian, { lines: 2, characters: 12345 }, false)).toMatch(
      /^Детали: 2 строки, 12\s345 знаков$/,
    );
    expect(sizeLine(english, { lines: 1, characters: 12345 }, false)).toBe(
      "Details: 1 line, 12,345 characters",
    );
  });

  it("UI-12: says that the rest was cut", () => {
    expect(sizeLine(english, { lines: 2, characters: 7 }, true)).toBe(
      "Details shown: 2 lines, 7 characters \u2014 the rest was cut",
    );
  });
});

describe("markText", () => {
  it("UI-12: writes the marks of runs and of direction characters", () => {
    expect(markText(english, { kind: "breaks", count: 101 })).toBe("\u23ce \u00d7101");
    expect(markText(english, { kind: "blanks", count: 200 })).toBe("\u2420 \u00d7200");
    expect(markText(english, { kind: "direction", name: "RLO" })).toBe("\u27e8RLO\u27e9");
  });
});
