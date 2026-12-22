import core from "highlight.js/lib/core";
import type { Emitter, HighlightResult, HLJSApi } from "highlight.js";
import { afterEach, describe, expect, it, vi } from "vitest";
import { highlightCode, type HighlightedPiece } from "./highlight";
import { CODE_LANGUAGES, codeLanguage, type CodeLanguage } from "./languages";

/** The instance the module made for itself, so that a test can count its calls and make it fail. */
const { made } = vi.hoisted(() => ({ made: [] as unknown[] }));
vi.mock("highlight.js/lib/core", async (importOriginal) => {
  const original = await importOriginal<{ default: HLJSApi }>();
  const newInstance = (): HLJSApi => {
    const instance = original.default.newInstance();
    made.push(instance);
    return instance;
  };
  return { default: Object.assign(Object.create(original.default) as HLJSApi, { newInstance }) };
});
const library = made[0] as HLJSApi;

afterEach(() => vi.restoreAllMocks());

function language(name: string): CodeLanguage {
  const found = codeLanguage(name);
  if (!found) throw new Error(`No language ${name}`);
  return found;
}

const highlight = (name: string, code: string): readonly HighlightedPiece[] | undefined =>
  highlightCode(code, language(name));

/** The pieces that have a kind, as `kind text`. */
const kinds = (name: string, code: string): string[] =>
  (highlight(name, code) ?? []).flatMap(({ kind, text }) => (kind ? [`${kind} ${text}`] : []));

const SAMPLES: ReadonlyArray<[name: string, code: string, expected: string[]]> = [
  [
    "bash",
    '#!/bin/bash\n# c\nif true; then echo "a $(ls)b"; fi',
    [
      "meta #!/bin/bash",
      "comment # c",
      "keyword if",
      "number true",
      "keyword then",
      "name echo",
      'string "a ',
      'string b"',
      "keyword fi",
    ],
  ],
  ["diff", "@@ -1 +1 @@\n-a\n+b\n c", ["meta @@ -1 +1 @@", "removed -a", "added +b"]],
  [
    "java",
    "/** @param a b */\n@Override\nclass A { int f() { return 1; } }",
    [
      "comment /** @param a b */",
      "meta @Override",
      "keyword class",
      "name A",
      "name int",
      "name f",
      "keyword return",
      "number 1",
    ],
  ],
  [
    "js",
    'const a = { b: `x${1 + "q"}y` };\nf(/re/);',
    [
      "keyword const",
      "property b",
      "string `x",
      "number 1",
      'string "q"',
      "string y`",
      "name f",
      "string /re/",
    ],
  ],
  ["json", '{"a": [1, "x\\n"]}', ['property "a"', "number 1", 'string "x\\n"']],
  [
    "python",
    '@dec\ndef f(a: int):\n    return f"a{b}c" # d',
    [
      "meta @dec",
      "keyword def",
      "name f",
      "name int",
      "keyword return",
      'string f"a',
      'string c"',
      "comment # d",
    ],
  ],
  ["ts", "interface A { a: string }", ["keyword interface", "property a", "name string"]],
  [
    "yaml",
    '# c\na: 1\nb: "x"',
    ["comment # c", "property a:", "number 1", "property b:", 'string "x"'],
  ],
];

describe("highlightCode", () => {
  for (const [name, code, expected] of SAMPLES) {
    it(`UI-45, STYLE-8: gives the pieces of ${name} their kinds, and joined they are the code`, () => {
      expect(kinds(name, code)).toEqual(expected);
      expect(
        highlight(name, code)
          ?.map(({ text }) => text)
          .join(""),
      ).toBe(code);
    });
  }

  it("UI-45: has a sample for every language with rules", () => {
    const tried = new Set(SAMPLES.map(([name]) => language(name)));
    expect(CODE_LANGUAGES.filter((one) => one.grammar && !tried.has(one))).toEqual([]);
  });

  it("STYLE-8: joins neighbours of one kind, and an unknown name takes the kind of what it is in", () => {
    make((emitter) => {
      open(emitter, "comment");
      emitter.addText("a");
      open(emitter, "doctag");
      emitter.addText("b");
      close(emitter);
      close(emitter);
      emitter.startScope("something.new");
      emitter.addText("c");
      emitter.endScope();
      emitter.addText("");
      emitter.addText("d");
      emitter.startScope("title.function");
      emitter.addText("e");
      emitter.endScope();
    });
    expect(highlight("java", "abcde")).toEqual([
      { text: "ab", kind: "comment" },
      { text: "cd" },
      { text: "e", kind: "name" },
    ]);
  });

  it("STYLE-8: takes the pieces of a language inside another one", () => {
    make((emitter, another) => {
      const inner = another();
      open(inner, "keyword");
      inner.addText("b");
      emitter.addText("a");
      emitter.__addSublanguage(inner, "x");
    });
    expect(highlight("js", "ab")).toEqual([{ text: "a" }, { text: "b", kind: "keyword" }]);
  });

  it("UI-45: plain text is not highlighted", () => {
    expect(highlight("text", "class A {}")).toBeUndefined();
  });

  it("UI-45: no code gives no pieces", () => {
    expect(highlight("java", "")).toEqual([]);
  });

  it("UI-45: code over the limits is not given to the library", () => {
    const call = vi.spyOn(library, "highlight");
    const lines = (chars: number): string => `${"x".repeat(99)}\n`.repeat(chars / 100);
    expect(highlight("json", lines(20_000))).toBeDefined();
    expect(highlight("json", `1\n${"1".repeat(1000)}\n1`)).toBeDefined();
    expect(call).toHaveBeenCalledTimes(2);

    expect(highlight("json", `${lines(20_000)}x`)).toBeUndefined();
    expect(highlight("json", `1\n${"1".repeat(1001)}\n1`)).toBeUndefined();
    expect(call).toHaveBeenCalledTimes(2);
  });

  it("UI-45: code that is nested thousands of times gives the code back or stays plain", () => {
    for (const [name, piece] of [
      ["js", "`${"],
      ["python", 'f"{'],
      ["bash", "$("],
      ["json", "["],
      ["java", "a<"],
    ] as const) {
      const code = `${piece.repeat(200)}\n`.repeat(30).slice(0, 20_000);
      const pieces = highlight(name, code);
      if (pieces) expect(pieces.map(({ text }) => text).join("")).toBe(code);
    }
  });

  it("UI-45: the code stays plain when the library throws or loses a part of it", () => {
    vi.spyOn(library, "highlight").mockImplementation(() => {
      throw new Error("no");
    });
    expect(highlight("java", "a")).toBeUndefined();
    vi.restoreAllMocks();
    make((emitter) => emitter.addText("class "));
    expect(highlight("java", "class A")).toBeUndefined();
  });

  it("ADR-0018: does not change the settings and languages that others share", () => {
    expect(core.listLanguages()).toEqual([]);
    expect(library.listLanguages()).toHaveLength(8);
  });
});

/** Makes the library say what `build` tells the collector of pieces, in place of what it would say itself. */
function make(build: (emitter: Emitter, another: () => Emitter) => void): void {
  const result = library.highlight("", { language: "java" });
  const Collector = result._emitter.constructor as new () => Emitter;
  const emitter = new Collector();
  build(emitter, () => new Collector());
  vi.spyOn(library, "highlight").mockReturnValue({
    ...result,
    _emitter: emitter,
  } as HighlightResult);
}

type Nodes = Emitter & { openNode(name: string): void; closeNode(): void };
const open = (emitter: Emitter, name: string): void => (emitter as Nodes).openNode(name);
const close = (emitter: Emitter): void => (emitter as Nodes).closeNode();
