import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { CODE_LANGUAGES, PLAIN_TEXT, codeLanguage, namedLanguage } from "./languages";

const spec = readFileSync(
  join(import.meta.dirname, "..", "..", "..", "..", "specs", "conversation.md"),
  "utf8",
);

describe("the languages of code", () => {
  it("UI-44: are those of the table of the spec, in its order", () => {
    const table = spec.split("### Languages of code")[1]?.split("\n## ")[0] ?? "";
    const rows = [...table.matchAll(/^\| \*\*(.+?)\*\* \| (.+) \|$/gm)].map(([, title, names]) => ({
      title,
      names: [...(names ?? "").matchAll(/`([^`]+)`/g)].map(([, name]) => name),
    }));
    expect(rows).toHaveLength(9);
    expect(CODE_LANGUAGES.map(({ title, names }) => ({ title, names }))).toEqual(rows);
  });

  it("UI-44: only plain text has no rules, and no name belongs to two languages", () => {
    expect(CODE_LANGUAGES.filter(({ grammar }) => !grammar)).toEqual([PLAIN_TEXT]);
    const names = CODE_LANGUAGES.flatMap((language) => language.names);
    expect(new Set(names).size).toBe(names.length);
  });

  it("UI-44: are found by any of their names, without regard to case", () => {
    expect(codeLanguage("TSX")?.title).toBe("TypeScript");
    expect(codeLanguage("Shell")?.title).toBe("Bash");
    expect(codeLanguage("txt")).toBe(PLAIN_TEXT);
    for (const word of ["rust", "", "constructor"]) expect(codeLanguage(word)).toBeUndefined();
  });

  it("UI-44: an unknown word is a language of its own without rules, unless it is long or has other characters", () => {
    for (const word of ["rust", "C++", "c#", "objective-c", "a.b_c", "x".repeat(20)]) {
      expect(namedLanguage(word)).toEqual({ title: word, names: [word] });
    }
    expect(namedLanguage("JAVA").title).toBe("Java");
    for (const word of ["x".repeat(21), "", "a\u3164", "<b>", "раст", "a b", "rust\n"]) {
      expect(namedLanguage(word)).toBe(PLAIN_TEXT);
    }
  });
});
