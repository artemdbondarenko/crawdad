import { describe, expect, it } from "vitest";
import { linesOfPieces, ShownCode } from "./code-lines";

const text = (value: string) => ({ kind: "text", text: value }) as const;
const mark = { kind: "invisible", label: "⟨U+200B⟩" } as const;

const linesIn = (code: ShownCode): Element[] => [
  ...code.element.querySelectorAll('code > [data-role="code-line"]'),
];

describe("linesOfPieces", () => {
  for (const [name, pieces, lines] of [
    ["one line", [text("a")], [[text("a")]]],
    ["several lines", [text("a\n\nb")], [[text("a\n")], [text("\n")], [text("b")]]],
    ["a blank last line", [text("a\n")], [[text("a\n")], []]],
    [
      "a mark inside a line",
      [text("a\nb"), mark, text("c\nd")],
      [[text("a\n")], [text("b"), mark, text("c\n")], [text("d")]],
    ],
    ["a mark at the start of a line", [text("a\n"), mark], [[text("a\n")], [mark]]],
    ["a line break after a mark", [mark, text("\nb")], [[mark, text("\n")], [text("b")]]],
    ["no code", [], [[]]],
  ] as const) {
    it(`UI-51: ${name}`, () => {
      expect(linesOfPieces(pieces)).toEqual(lines);
    });
  }
});

describe("ShownCode", () => {
  it("UI-51: a line is an element with its line break, and the lines joined are the code without numbers", () => {
    const code = new ShownCode(document);
    code.update("a\n\n\tb\u200b", true);
    expect(linesIn(code).map((line) => line.textContent)).toEqual(["a\n", "\n", "\tb⟨U+200B⟩"]);
    expect(code.element.textContent).toBe("a\n\n\tb⟨U+200B⟩");
  });

  it("UI-49, UI-51: the lines that did not change stay the same elements while the code grows", () => {
    const code = new ShownCode(document);
    code.update("a\nb", true);
    const before = linesIn(code);
    const observer = new MutationObserver(() => {});
    observer.observe(code.element, { childList: true, subtree: true });

    code.update("a\nbc\nd", true);

    const removed = observer.takeRecords().flatMap((record) => [...record.removedNodes]);
    expect(removed).toEqual([]);
    expect(linesIn(code).slice(0, 2)).toEqual(before);
    expect(code.element.textContent).toBe("a\nbc\nd");
  });

  it("UI-51: takes the lines apart and puts them together again", () => {
    const code = new ShownCode(document);
    code.update("a\nb", false);
    expect(code.element.innerHTML).toBe("<code>a\nb</code>");
    code.update("a\nb", true);
    expect(linesIn(code)).toHaveLength(2);
    code.update("a\nb", false);
    expect(code.element.innerHTML).toBe("<code>a\nb</code>");
  });
});
