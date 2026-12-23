import { textsOf } from "@crawdad/shared";
import { describe, expect, it } from "vitest";
import { linesOfPieces, ShownCode } from "./code-lines";

const text = (value: string) => ({ kind: "text", text: value }) as const;
const mark = { kind: "invisible", name: "U+200B", count: 1 } as const;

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
    const code = new ShownCode(document, textsOf("en"));
    code.update("a\n\n\tb\u200b", true);
    expect(linesIn(code).map((line) => line.textContent)).toEqual(["a\n", "\n", "\tb⟨U+200B⟩"]);
    expect(code.element.textContent).toBe("a\n\n\tb⟨U+200B⟩");
  });

  it("UI-49, UI-51: the lines that did not change stay the same elements while the code grows", () => {
    const code = new ShownCode(document, textsOf("en"));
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

  it("UI-48: the lines after the 20th are in an element that is hidden while the block is folded", () => {
    const code = new ShownCode(document, textsOf("en"));
    const source = Array.from({ length: 30 }, (_, index) => index).join("\n");
    code.update(source, true);
    code.fold(true);
    const [rest] = code.element.querySelectorAll<HTMLElement>("code > [data-role=code-rest]");
    expect(rest?.hidden).toBe(true);
    expect(rest?.childElementCount).toBe(10);
    expect(linesIn(code)).toHaveLength(20);
    expect(code.element.textContent).toBe(source);
    code.fold(false);
    expect(rest?.hidden).toBe(false);
  });

  it("UI-51: takes the lines apart and puts them together again", () => {
    const code = new ShownCode(document, textsOf("en"));
    code.update("a\nb", false);
    expect(code.element.innerHTML).toBe("<code>a\nb</code>");
    code.update("a\nb", true);
    expect(linesIn(code)).toHaveLength(2);
    code.update("a\nb", false);
    expect(code.element.innerHTML).toBe("<code>a\nb</code>");
  });

  it("UI-45, UI-51, STYLE-8: a piece of several lines is taken apart by lines, and the text stays the same", () => {
    const code = new ShownCode(document, textsOf("en"));
    const source = "/* a\nb */ c";
    const highlighted = [{ text: "/* a\nb */", kind: "comment" }, { text: " c" }] as const;
    code.update(source, true, highlighted);
    expect(linesIn(code).map((line) => line.innerHTML)).toEqual([
      '<span data-token="comment">/* a\n</span>',
      '<span data-token="comment">b */</span> c',
    ]);
    expect(code.element.textContent).toBe(source);

    code.update(source, false, highlighted);
    expect(code.element.innerHTML).toBe(
      '<code><span data-token="comment">/* a\nb */</span> c</code>',
    );
  });

  it("UI-49: a piece that grew stays the same element", () => {
    const code = new ShownCode(document, textsOf("en"));
    code.update("//a", false, [{ text: "//a", kind: "comment" }]);
    const piece = code.element.querySelector("[data-token]");
    code.update("//ab", false, [{ text: "//ab", kind: "comment" }]);
    expect(code.element.querySelector("[data-token]")).toBe(piece);
    expect(piece?.textContent).toBe("//ab");
    code.update("//ab", false, [{ text: "//ab", kind: "string" }]);
    expect(code.element.innerHTML).toBe('<code><span data-token="string">//ab</span></code>');
  });
});
