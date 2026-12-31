import { describe, expect, it } from "vitest";
import { textsOf } from "@crawdad/shared";
import { nameLine, pathNodes } from "./file-path";

const texts = textsOf("en");

function shown(name: string): string {
  const line = document.createElement("p");
  line.append(...pathNodes(document, texts, name));
  return line.textContent;
}

describe("a path as the owner sees it", () => {
  it.each([
    ["src/app.ts", "src/app.ts"],
    ["photo\u202Egpj.sh", "photo⟨RLO⟩gpj.sh"],
    ["a\u200Bb", "a⟨U+200B⟩b"],
    ["a\tb\nc", "a⟨U+0009⟩b⟨U+000A⟩c"],
    ["\\xff\\xFE.txt", "⟨0xFF⟩⟨0xFE⟩.txt"],
    ["a\\\\xff", "a\\xff"],
    ["\\\\", "\\"],
  ])("VIEW-5: %j is shown as %s", (name, expected) => {
    expect(shown(name)).toBe(expected);
  });

  it("VIEW-5: a mark is an element of its own, unlike the same characters in a name", () => {
    const line = document.createElement("p");
    line.append(...pathNodes(document, texts, "⟨RLO⟩\u202E"));
    expect([...line.children].map((mark) => mark.outerHTML)).toEqual([
      '<span data-role="invisible">⟨RLO⟩</span>',
    ]);
  });

  it("VIEW-5: a long name keeps its end apart, a short one is whole", () => {
    const parts = (name: string): string[] =>
      [...nameLine(document, texts, name).children].map((part) => part.textContent);
    expect(parts("short.ts")).toEqual(["short.ts"]);
    expect(parts("a".repeat(23))).toHaveLength(1);
    expect(parts("a".repeat(24))).toHaveLength(2);
    expect(parts("a_very_long_name_of_a_file.test.ts")).toEqual([
      "a_very_long_name_of_a_",
      "file.test.ts",
    ]);
    // A mark is not cut, and counts as one.
    expect(parts(`${"a".repeat(20)}\u202Ebcdefg.ts`)).toEqual(["a".repeat(18), "aa⟨RLO⟩bcdefg.ts"]);
  });
});
