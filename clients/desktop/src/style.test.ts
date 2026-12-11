import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import postcss from "postcss";
import { describe, expect, it } from "vitest";
import { allRules, layerOf, loadSheets, parseImport, ruleFor } from "./css.test-helper";

const src = import.meta.dirname;
const entry = join(src, "css", "page.css");
const sheets = loadSheets(entry);

/** The tokens of the table in `STYLE-3` of the spec, so the CSS and the spec cannot drift apart. */
const specTokens = (() => {
  const spec = readFileSync(join(src, "..", "..", "..", "specs", "client-ui.md"), "utf8");
  const section = spec.slice(spec.indexOf("- **STYLE-3.**"), spec.indexOf("- **STYLE-4.**"));
  return new Set(section.match(/--cd-[a-z0-9-]+/g));
})();

/** Properties whose values `STYLE-3` says a widget takes only from the tokens. */
const TOKEN_PROPERTIES =
  /^(color|background(-color)?|border(-[a-z]+)*|outline(-[a-z]+)?|font|font-family|font-size|line-height|margin(-[a-z]+)?|padding(-[a-z]+)?|gap|row-gap|column-gap)$/;

/** Keywords a widget may still write in those values: styles of lines and fonts, and CSS-wide words. */
const KEYWORDS = new Set([
  "solid",
  "dashed",
  "dotted",
  "double",
  "none",
  "bold",
  "normal",
  "italic",
  "auto",
  "inherit",
  "initial",
  "unset",
  "transparent",
  "currentcolor",
  "calc",
]);

/** What in a value is not a token, `0`, a unitless factor of `calc` or an allowed keyword. */
function literalsIn(value: string): string[] {
  const rest = value.replace(/var\(--cd-[a-z0-9-]+\)/g, " ");
  const literals = [...rest.matchAll(/#[0-9a-f]+|\d*\.?\d+[a-z%]+|[a-z-]+\(?/gi)]
    .map((match) => match[0])
    .filter((word) => !KEYWORDS.has(word.replace(/\($/, "").toLowerCase()));
  return literals;
}

const ui = (name: string): string => join(src, "ui-default", name);

describe("the page CSS", () => {
  it("STYLE-2: declares the layers base, widgets, layout, theme first, in this order", () => {
    const first = postcss
      .parse(readFileSync(entry, "utf8"))
      .nodes.find((node) => node.type !== "comment");

    expect(first?.type).toBe("atrule");
    expect(first?.toString().replace(/\s+/g, " ")).toBe("@layer base, widgets, layout, theme");
  });

  it("STYLE-2: imports the layout and the style of default into layout and theme, from the build", () => {
    const imports = postcss
      .parse(readFileSync(entry, "utf8"))
      .nodes.filter((node) => node.type === "atrule" && node.name === "import")
      .map((node) => parseImport(node.type === "atrule" ? node.params : ""));

    expect(imports).toContainEqual({ url: "../ui-default/layout.css", layer: "layout" });
    expect(imports).toContainEqual({ url: "../ui-default/style.css", layer: "theme" });
    expect(imports.every((target) => !target.url.startsWith("/"))).toBe(true);
    expect(sheets.map((sheet) => sheet.file)).toEqual(
      expect.arrayContaining([ui("layout.css"), ui("style.css")]),
    );
  });

  it("STYLE-2: the files of default have no @layer of their own", () => {
    for (const name of readdirSync(join(src, "ui-default"))) {
      const root = postcss.parse(readFileSync(ui(name), "utf8"));
      let layers = 0;
      root.walkAtRules("layer", () => {
        layers += 1;
      });
      expect(layers, name).toBe(0);
    }
  });

  it("STYLE-2: puts every rule of the page into one of the four layers", () => {
    const layers = new Set(allRules(sheets).map((rule) => layerOf(rule)));

    expect([...layers].sort()).toEqual(["base", "layout", "theme", "widgets"]);
  });

  it("STYLE-3: base gives every token of the spec a value, and no other token", () => {
    const defined = new Set<string>();
    for (const rule of allRules(sheets).filter((rule) => layerOf(rule) === "base")) {
      rule.walkDecls(/^--cd-/, (decl) => {
        expect(decl.value.trim(), decl.prop).not.toBe("");
        defined.add(decl.prop);
      });
    }

    expect(specTokens.size).toBeGreaterThan(10);
    expect([...defined].sort()).toEqual([...specTokens].sort());
  });

  it("STYLE-3: widgets take colours, fonts, sizes of text, radii, spacing and borders from tokens", () => {
    const widgetRules = allRules(sheets).filter((rule) => layerOf(rule) === "widgets");
    const offending: string[] = [];
    const used = new Set<string>();
    for (const rule of widgetRules) {
      rule.walkDecls((decl) => {
        for (const token of decl.value.match(/--cd-[a-z0-9-]+/g) ?? []) used.add(token);
        if (!TOKEN_PROPERTIES.test(decl.prop)) return;
        const literals = literalsIn(decl.value);
        if (literals.length > 0) offending.push(`${rule.selector} { ${decl.prop}: ${decl.value} }`);
      });
    }

    expect(widgetRules.length).toBeGreaterThan(0);
    expect(offending).toEqual([]);
    expect([...used].filter((token) => !specTokens.has(token))).toEqual([]);
  });

  it("STYLE-3: the check of widget values tells tokens from literal values", () => {
    expect(literalsIn("calc(var(--cd-border-width) * 4) solid var(--cd-color-user)")).toEqual([]);
    expect(literalsIn("0 calc(var(--cd-space) / 2)")).toEqual([]);
    expect(literalsIn("4px solid #2563eb")).toEqual(["4px", "#2563eb"]);
    expect(literalsIn("rgb(0 0 0)")).toEqual(["rgb("]);
    expect(literalsIn("monospace")).toEqual(["monospace"]);
    expect(literalsIn("var(--other)")).toEqual(["var(", "--other"]);
  });

  it("STYLE-4, UI-19: the look of a kind of entry is in the widgets layer, from its token", () => {
    for (const kind of ["user", "agent", "notice", "error"]) {
      const rule = ruleFor(sheets, `li[data-kind="${kind}"]`);
      expect(layerOf(rule), kind).toBe("widgets");
      expect(rule.toString(), kind).toContain(`var(--cd-color-${kind})`);
    }
  });
});
