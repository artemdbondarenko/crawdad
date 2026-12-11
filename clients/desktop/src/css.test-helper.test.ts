import { mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import {
  allRules,
  declarationsOf,
  layerOf,
  loadSheets,
  parseImport,
  ruleFor,
} from "./css.test-helper";

function files(contents: Record<string, string>): string {
  const dir = mkdtempSync(join(tmpdir(), "crawdad-css-"));
  for (const [name, text] of Object.entries(contents)) {
    mkdirSync(join(dir, name, ".."), { recursive: true });
    writeFileSync(join(dir, name), text);
  }
  return dir;
}

describe("the CSS test helper", () => {
  it("finds a rule outside any layer and inside nested @layer blocks, and reports its layer", () => {
    const dir = files({
      "page.css": `
        a, b { color: red; }
        @layer x { @media (width > 1px) { .c { color: blue; } } @layer y { .d { margin: 0; } } }`,
    });
    const sheets = loadSheets(join(dir, "page.css"));

    expect(declarationsOf(ruleFor(sheets, "b"))).toBe("color: red;");
    expect(layerOf(ruleFor(sheets, "a"))).toBeUndefined();
    expect(layerOf(ruleFor(sheets, ".c"))).toBe("x");
    expect(layerOf(ruleFor(sheets, ".d"))).toBe("x.y");
    expect(() => ruleFor(sheets, "a.b")).toThrow(/no rule for a\.b/);
  });

  it("follows relative imports in cascade order and puts imported files into their layer", () => {
    const dir = files({
      "css/page.css": `
        @layer one, two;
        @import "./one.css" layer(one);
        @import url("../two/two.css") layer(two);
        @import "./plain.css";`,
      "css/one.css": `@layer inner { .a { color: red; } }`,
      "two/two.css": `.a { color: blue; } @keyframes spin { from { opacity: 0; } }`,
      "css/plain.css": `.p { color: green; }`,
    });
    const sheets = loadSheets(join(dir, "css/page.css"));

    expect(sheets.map((sheet) => sheet.layer)).toEqual([undefined, "one", "two", undefined]);
    expect(declarationsOf(ruleFor(sheets, ".a"))).toBe("color: blue;");
    expect(layerOf(ruleFor(sheets, ".a"))).toBe("two");
    expect(layerOf(ruleFor(sheets, ".p"))).toBeUndefined();
    const rules = allRules(sheets);
    expect(rules.map((rule) => rule.selector)).toEqual([".a", ".a", ".p"]);
    expect(rules.map((rule) => layerOf(rule))).toEqual(["one.inner", "two", undefined]);
  });

  it("reads the forms of @import and refuses what it cannot resolve", () => {
    expect(parseImport(`"a.css"`)).toEqual({ url: "a.css", layer: undefined });
    expect(parseImport(`url('/ui/style.css') layer(theme)`)).toEqual({
      url: "/ui/style.css",
      layer: "theme",
    });
    expect(() => parseImport("url(a.css)")).toThrow(/cannot read/);

    const dir = files({ "page.css": `@import url("/ui/style.css") layer(theme);` });
    expect(() => loadSheets(join(dir, "page.css"))).toThrow(/not a relative path/);
  });
});
