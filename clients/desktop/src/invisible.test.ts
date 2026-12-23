import { describe, expect, it } from "vitest";
import { examineCode } from "./invisible";

/** The code as it is read on the page, marks included. */
const shown = (code: string): string =>
  examineCode(code)
    .pieces.map((piece) =>
      piece.kind === "text"
        ? piece.text
        : piece.count === 1
          ? `⟨${piece.name}⟩`
          : `⟨${piece.name} ×${piece.count}⟩`,
    )
    .join("");

describe("examineCode", () => {
  for (const [what, code, reading] of [
    ["a direction character", "a\u202eb", "a⟨RLO⟩b"],
    ["a zero width space", "let a\u200b = 1;", "let a⟨U+200B⟩ = 1;"],
    ["a run of a letter that shows as blank", `a${"\u3164".repeat(20)}b`, "a⟨U+3164 ×20⟩b"],
    [
      "different ones next to each other",
      "\u200b\u200b\u200d\u200b",
      "⟨U+200B ×2⟩⟨U+200D⟩⟨U+200B⟩",
    ],
    ["a run of a tag character", "\u{e0041}\u{e0041}", "⟨U+E0041 ×2⟩"],
    ["an escape", "\u001b[31m", "⟨U+001B⟩[31m"],
    ["a null", "\u0000", "⟨U+0000⟩"],
    ["a no-break space", "a\u00a0b", "a⟨U+00A0⟩b"],
    ["an ideographic space", "\u3000", "⟨U+3000⟩"],
    ["a line separator", "a\u2028b", "a⟨U+2028⟩b"],
    ["a carriage return alone", "a\rb", "a⟨U+000D⟩b"],
    ["a braille blank", "\u2800", "⟨U+2800⟩"],
    ["a variation selector", "\u2764\ufe0f", "\u2764⟨U+FE0F⟩"],
  ] as const) {
    it(`UI-46: shows ${what} as a mark`, () => {
      expect(shown(code)).toBe(reading);
      expect(examineCode(code).pieces).not.toContainEqual({ kind: "text", text: "" });
    });
  }

  it("UI-46: the space, the tab and the line break are no marks, nor is what can be seen", () => {
    const code = "\tif (a)  {\n\n    \u00e9 = '⟨U+200B⟩ \u{1f600}';\n}\n";
    expect(examineCode(code)).toEqual({
      pieces: [{ kind: "text", text: code }],
      invisible: 0,
      control: 0,
      copied: code,
    });
  });

  it("UI-46: counts every invisible character, and those that are control characters apart", () => {
    const { invisible, control } = examineCode("\u001b\u001b\u200b\u{e0041}\u0085\ta\u007f\n");
    expect({ invisible, control }).toEqual({ invisible: 6, control: 4 });
  });

  it("UI-47: what is copied is the code without its control characters, and nothing else is left out", () => {
    expect(examineCode("a\u200b\u001b[1m\tb\u202e\n\u0000c\u00a0\r").copied).toBe(
      "a\u200b[1m\tb\u202e\nc\u00a0",
    );
  });

  it("UI-46: code without a character has no pieces", () => {
    expect(examineCode("").pieces).toEqual([]);
  });

  it("UI-46: reads the longest code of a text at once", () => {
    const code = `${"a\u200b".repeat(60_000)}${"\u3164".repeat(60_000)}`;
    const start = performance.now();
    expect(examineCode(code).invisible).toBe(120_000);
    expect(performance.now() - start).toBeLessThan(1000);
  });
});

describe("highlighted code", () => {
  it("UI-45, UI-46: a mark inside a piece stays a mark, a run of it is one, and nothing of the code is lost", () => {
    const zero = "\u200b";
    expect(
      examineCode(`ab${zero}${zero}cd e`, [
        { text: `ab${zero}`, kind: "string" },
        { text: `${zero}c`, kind: "keyword" },
        { text: "d" },
      ]).pieces,
    ).toEqual([
      { kind: "text", text: "ab", token: "string" },
      { kind: "invisible", name: "U+200B", count: 2 },
      { kind: "text", text: "c", token: "keyword" },
      { kind: "text", text: "d" },
      { kind: "text", text: " e" },
    ]);
  });
});
