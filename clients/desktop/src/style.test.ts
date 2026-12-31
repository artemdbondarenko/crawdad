import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import postcss from "postcss";
import { describe, expect, it } from "vitest";
import { allRules, layerOf, loadPage, parseImport, PUBLIC, ruleFor } from "./css.test-helper";

const src = import.meta.dirname;
const entry = join(src, "css", "page.css");
const sheets = loadPage();
const uiCss = join(PUBLIC, "assets", "ui.css");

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

/** The colours of `default` that are not of Solarized (`UIPKG-10`). */
const SHADES: Readonly<Record<string, string>> = {
  "--cd-color-request-bg": "#2d3a3f",
  "--cd-color-trust-bg": "#2d3a3f",
  "--cd-color-confirm-bg": "#2d3a3f",
  "--cd-color-code-invisible-bg": "#c8357e",
  "--cd-color-code-number": "#898cca",
  "--cd-color-code-name": "#3c96d4",
  "--cd-color-code-meta": "#d87649",
  "--cd-color-code-added-bg": "#284c26",
  "--cd-color-code-removed-bg": "#422d34",
  "--cd-color-change-new": "#a5bd00",
  "--cd-color-change-changed": "#dba90f",
  "--cd-color-change-deleted": "#ff7b72",
  "--cd-color-change-renamed": "#5cb3f0",
  "--cd-color-file-java": "#e76f00",
  "--cd-color-file-javascript": "#f0db4f",
  "--cd-color-file-typescript": "#4a9fe0",
  "--cd-color-file-python": "#6fb1e4",
  "--cd-color-file-bash": "#89c765",
  "--cd-color-file-json": "#c9a0dc",
  "--cd-color-file-yaml": "#e57373",
  "--cd-color-file-diff": "#d8a657",
  "--cd-color-file-markdown": "#9ab8c4",
  "--cd-color-file-picture": "#4db6ac",
  "--cd-color-file-other": "#a0aab0",
};

/** The kinds of pieces of code that have a colour of the text (`STYLE-8`). */
const KINDS = ["comment", "keyword", "string", "number", "name", "property", "meta"];

/** What can happen to a file, and the types whose icons have a colour of their own (`VIEW-3`). */
const CHANGES = ["new", "changed", "deleted", "renamed"];
const FILES = "java javascript typescript python bash json yaml diff markdown picture other".split(
  " ",
);

/** The contrast of two colours as WCAG counts it, from 1 to 21. */
function contrast(one: string, other: string): number {
  const luminance = (colour: string): number => {
    const full = colour.length === 4 ? colour.replace(/[0-9a-f]/gi, "$&$&") : colour;
    const [red = 0, green = 0, blue = 0] = [1, 3, 5]
      .map((at) => parseInt(full.slice(at, at + 2), 16) / 255)
      .map((part) => (part <= 0.04045 ? part / 12.92 : ((part + 0.055) / 1.055) ** 2.4));
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
  };
  const [lighter = 0, darker = 0] = [luminance(one), luminance(other)].sort((a, b) => b - a);
  return (lighter + 0.05) / (darker + 0.05);
}

/** The tokens a rule for `:root` sets. */
function tokensOf(css: string): Map<string, string> {
  const tokens = new Map<string, string>();
  postcss.parse(css).walkDecls(/^--cd-/, (decl) => {
    tokens.set(decl.prop, decl.value);
  });
  return tokens;
}

const ui = (name: string): string => join(PUBLIC, "ui", name);

/** The `@import`s of a file, in order. */
const importsOf = (file: string) =>
  postcss
    .parse(readFileSync(file, "utf8"))
    .nodes.filter((node) => node.type === "atrule" && node.name === "import")
    .map((node) => parseImport(node.type === "atrule" ? node.params : ""));

describe("the page CSS", () => {
  it.each([entry, uiCss])(
    "STYLE-2: %s declares the layers base, widgets, layout, theme first, in this order",
    (file) => {
      const first = postcss
        .parse(readFileSync(file, "utf8"))
        .nodes.find((node) => node.type !== "comment");

      expect(first?.type).toBe("atrule");
      expect(first?.toString().replace(/\s+/g, " ")).toBe("@layer base, widgets, layout, theme");
    },
  );

  it("STYLE-2: the built entry imports only the client's own CSS, by relative paths", () => {
    const imports = importsOf(entry);

    expect(imports.map((target) => target.layer)).toEqual([
      "base",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
      "widgets",
    ]);
    expect(imports.every((target) => !target.url.startsWith("/"))).toBe(true);
  });

  it("STYLE-2, UIPKG-4: /assets/ui.css is exactly the layout and the style of /ui/ in their layers", () => {
    const root = postcss.parse(readFileSync(uiCss, "utf8"));
    const kinds = root.nodes
      .filter((node) => node.type !== "comment")
      .map((node) => (node.type === "atrule" ? node.name : node.type));

    expect(kinds).toEqual(["layer", "import", "import"]);
    expect(importsOf(uiCss)).toEqual([
      { url: "/ui/layout.css", layer: "layout" },
      { url: "/ui/style.css", layer: "theme" },
    ]);
    expect(sheets.map((sheet) => sheet.file)).toEqual(
      expect.arrayContaining([ui("layout.css"), ui("style.css")]),
    );
  });

  it("STYLE-2: the CSS files of default have no @layer of their own", () => {
    const css = readdirSync(join(PUBLIC, "ui")).filter((name) => name.endsWith(".css"));
    expect(css.sort()).toEqual(["layout.css", "style.css"]);
    for (const name of css) {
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
    for (const kind of ["user", "notice", "error"]) {
      const rule = ruleFor(sheets, `li[data-kind="${kind}"]`);
      expect(layerOf(rule), kind).toBe("widgets");
      expect(rule.toString(), kind).toContain(`var(--cd-color-${kind})`);
    }
  });

  it("UIPKG-10: default sets every colour, from the palette of Solarized or a shade of its own", () => {
    const palette = new Set(
      (
        "#002b36 #073642 #586e75 #657b83 #839496 #93a1a1 #eee8d5 #fdf6e3 " +
        "#b58900 #cb4b16 #dc322f #d33682 #6c71c4 #268bd2 #2aa198 #859900"
      ).split(" "),
    );
    const colours = new Map<string, string>();
    postcss.parse(readFileSync(ui("style.css"), "utf8")).walkDecls((decl) => {
      if (decl.prop.startsWith("--cd-color-")) colours.set(decl.prop, decl.value);
      else {
        for (const value of decl.value.match(/#[0-9a-f]+/gi) ?? []) {
          // The one shade of its own here is the background of the owner's texts.
          const known = palette.has(value) || value === "#001f27";
          expect(known, `${decl.prop}: ${value}`).toBe(true);
        }
      }
    });
    expect([...colours.keys()].sort()).toEqual(
      [...specTokens].filter((token) => token.startsWith("--cd-color-")).sort(),
    );
    for (const [token, value] of colours) {
      const shade = SHADES[token];
      if (shade) expect(value, token).toBe(shade);
      else expect(palette.has(value), `${token}: ${value}`).toBe(true);
    }
  });

  it("UIPKG-10: in base the newer colours come from the older ones, so an older style stays readable", () => {
    const base = ruleFor(sheets.slice(0, 2), ":root").toString();
    const kinds = [...KINDS, "added-bg", "removed-bg", "bg"].map((kind) => `code-${kind}`);
    for (const name of [
      "surface",
      "warning",
      "recording",
      "dictated-bg",
      "request-bg",
      "trust-bg",
      "confirm-bg",
      ...kinds,
      ...CHANGES.map((change) => `change-${change}`),
      ...FILES.map((type) => `file-${type}`),
    ]) {
      expect(base).toMatch(new RegExp(`--cd-color-${name}: var\\(--cd-color-`));
    }
  });

  it("STYLE-3, UIPKG-10: the mark of an invisible character is read on its plate, in base and in default", () => {
    for (const file of [join(src, "css", "base.css"), ui("style.css")]) {
      const tokens = tokensOf(readFileSync(file, "utf8"));
      const plate = tokens.get("--cd-color-code-invisible-bg") ?? "";
      const text = tokens.get("--cd-color-code-invisible-fg") ?? "";
      expect(contrast(plate, text), file).toBeGreaterThanOrEqual(4.5);
      // UI-46: a colour of its own, which nothing else has.
      expect([...tokens.values()].filter((value) => value === plate)).toHaveLength(1);
    }
    expect(ruleFor(sheets, '[data-role="invisible"]').toString()).toContain(
      "background: var(--cd-color-code-invisible-bg)",
    );
  });

  it("STYLE-8, UIPKG-10: every kind of code has a colour of its own that is read, and nothing else of its look", () => {
    const tokens = tokensOf(readFileSync(ui("style.css"), "utf8"));
    const value = (name: string): string => tokens.get(`--cd-color-${name}`) ?? "";
    const colours = KINDS.map((kind) => value(`code-${kind}`));
    for (const colour of colours) {
      expect(contrast(colour, value("code-bg")), colour).toBeGreaterThanOrEqual(4.5);
    }
    expect(new Set([...colours, value("code-invisible-bg")]).size).toBe(KINDS.length + 1);
    for (const kind of ["added", "removed"]) {
      expect(contrast(value("fg"), value(`code-${kind}-bg`))).toBeGreaterThanOrEqual(4.5);
    }

    const rules = [...allRules(sheets)].filter((rule) => rule.selector.includes("data-token"));
    expect(rules.map((rule) => rule.toString().replace(/\s+/g, " "))).toEqual([
      ...KINDS.map((kind) => `[data-token="${kind}"] { color: var(--cd-color-code-${kind}); }`),
      ...["added", "removed"].map(
        (kind) => `[data-token="${kind}"] { background: var(--cd-color-code-${kind}-bg); }`,
      ),
    ]);
  });

  it("VIEW-3, UIPKG-10: every change of a file has a colour of its own, and the icons are read on the page and on a row", () => {
    const tokens = tokensOf(readFileSync(ui("style.css"), "utf8"));
    const value = (name: string): string => tokens.get(`--cd-color-${name}`) ?? "";
    const changes = CHANGES.map((change) => value(`change-${change}`));
    const files = FILES.map((type) => value(`file-${type}`));
    expect(new Set(changes).size).toBe(CHANGES.length);
    for (const colour of [...changes, ...files]) {
      expect(contrast(colour, value("bg")), colour).toBeGreaterThanOrEqual(4.5);
    }
    // Names are text also on the row that is chosen; a picture needs less.
    for (const colour of changes)
      expect(contrast(colour, value("surface")), colour).toBeGreaterThanOrEqual(4.5);
    for (const colour of files)
      expect(contrast(colour, value("surface")), colour).toBeGreaterThanOrEqual(3);

    for (const change of CHANGES) {
      const rule = allRules(sheets).find(({ selector }) =>
        selector.startsWith(`[data-role="changes-file"][data-change="${change}"]`),
      );
      expect(rule?.toString()).toContain(`color: var(--cd-color-change-${change})`);
    }
    expect(
      ruleFor(
        sheets,
        '[data-role="changes-file"][data-change="deleted"] [data-role="file-name"] > *',
      ).toString(),
    ).toContain("line-through");
  });

  it("UI-43, UI-46: a block of code has a border, and its red sign explains itself without taking the pointer", () => {
    const block = ruleFor(sheets, '[data-role="code-block"]').toString();
    expect(block).toContain("border: var(--cd-border-width) solid var(--cd-color-border)");
    expect(block).toContain("background: var(--cd-color-code-bg)");
    expect(ruleFor(sheets, '[data-role="code-warning"]').toString()).toContain(
      "background: var(--cd-color-error)",
    );
    const text = '[data-role="code-warning-text"]';
    const hidden = ruleFor(sheets, text).toString();
    expect(hidden).toContain("visibility: hidden");
    expect(hidden).toContain("pointer-events: none");
    // The pointer has to be on the sign, not on the words of the button; the focus only from the keyboard.
    const showing = allRules(sheets).filter(({ selector }) => selector.includes(` + ${text}`));
    expect(showing.map(({ selectors }) => selectors)).toEqual([
      [
        `[data-role="code-copy"]:has([data-role="code-warning"]:hover) + ${text}`,
        `[data-role="code-copy"]:focus-visible + ${text}`,
      ],
    ]);
    expect(showing[0]?.toString()).toContain("visibility: visible");
  });

  it("UI-46: the sign takes the pointer around it too, without making the button larger", () => {
    expect(ruleFor(sheets, '[data-role="code-warning"]').toString()).toContain(
      "position: relative",
    );
    const area = ruleFor(sheets, '[data-role="code-warning"]::before').toString();
    expect(area).toContain("position: absolute");
    expect(area).toMatch(/inset: (calc\(var\(--cd-space\) [/*] -\d\)\s*){4};/);
  });

  it("UI-51: the numbers of lines are drawn beside the code, and no screen reader reads them", () => {
    const line = ruleFor(sheets, '[data-role="code-line"]').toString();
    expect(line).toContain("counter-increment: code-line");
    const number = ruleFor(sheets, '[data-role="code-line"]::before').toString();
    // The second value wins where the browser knows it.
    expect(number).toMatch(/content: counter\(code-line\);\s*content: counter\(code-line\) \/ "";/);
    expect(number).toContain("position: absolute");
    expect(number).toContain("user-select: none");
  });

  it("UI-48: the arrow of the strip stays in sight, and nothing around the code keeps it from that", () => {
    expect(ruleFor(sheets, '[data-role="code-fold-arrow"]').toString()).toContain(
      "position: sticky",
    );
    for (const selector of ['[data-role="code-block"]', '[data-role="code-fold"]']) {
      expect(ruleFor(sheets, selector).toString()).not.toMatch(/overflow|contain:/);
    }
  });

  it("the contrast is counted as WCAG does", () => {
    expect(contrast("#000", "#ffffff")).toBeCloseTo(21, 5);
    expect(contrast("#93a1a1", "#002b36")).toBeCloseTo(5.61, 2);
  });

  it("UI-41: a request, the question and the warning have a background, a tool call a look of its own", () => {
    for (const [role, token] of [
      ["request", "request"],
      ["trust", "trust"],
      ["mode-confirm", "confirm"],
    ]) {
      const rule = allRules(sheets).find(
        (one) => layerOf(one) === "widgets" && one.selector === `[data-role="${role}"]`,
      );
      expect(rule?.toString(), role).toContain(`background: var(--cd-color-${token}-bg)`);
    }
    const tool = ruleFor(sheets, '[data-role="tool"]');
    expect(layerOf(tool)).toBe("widgets");
    expect(tool.toString()).toContain("var(--cd-color-muted)");
    // STYLE-4: one rule of the style has the whole look of these lines.
    expect(readFileSync(ui("style.css"), "utf8")).not.toContain("[data-intermediate]");
    const styled = ruleFor(sheets, '[data-role="messages"] [data-role="tool"]');
    expect(layerOf(styled)).toBe("theme");
    for (const part of ["color: #839496", "font-family:", "font-style: italic"]) {
      expect(styled.toString()).toContain(part);
    }
  });

  it("UI-41, UIPKG-9, STYLE-4: one rule of the style has the whole look of the owner's texts", () => {
    const own = ruleFor(sheets, '[data-role="messages"] > [data-kind="user"]');
    expect(layerOf(own)).toBe("theme");
    for (const part of ["margin-left: auto", "background: #001f27", "color: var(--cd-color-fg)"]) {
      expect(own.toString()).toContain(part);
    }
    for (const role of ["pinned-question", "jump-question"]) {
      const pinned = ruleFor(sheets, `[data-role="${role}"]`);
      expect(layerOf(pinned)).toBe("theme");
      expect(pinned.toString()).toContain("background: #001f27");
      expect(pinned.toString()).toContain("color: var(--cd-color-fg)");
    }
    // UI-19: the border of the kind stays, on the other side.
    expect(own.toString()).toMatch(/border-right:[^;]*var\(--cd-color-user\)/);
  });

  it("UI-19: the label of a kind is a plate that no rendered text of an answer has", () => {
    const label = ruleFor(sheets, '[data-role="kind-label"]').toString();
    expect(label).toContain("background: var(--cd-color-surface)");
    expect(label).toMatch(/border: var\(--cd-border-width\) solid/);
    // Code in a line, the one inline element that could sit alone on a line, has no plate of its own.
    const plates = allRules(sheets).filter(
      (rule) =>
        /(^|[\s>(,])code\b/.test(rule.selector) && /background|border:/.test(rule.toString()),
    );
    expect(plates.map((rule) => rule.selector)).toEqual([]);
  });

  it("UI-17, STYLE-5: code of an answer wraps, and a link keeps the direction of its address", () => {
    const pre = ruleFor(sheets, 'li[data-kind="agent"] pre').toString();
    expect(pre).toContain("white-space: pre-wrap");
    expect(pre).toContain("overflow-wrap: anywhere");
    expect(ruleFor(sheets, 'li[data-kind="agent"] a').toString()).toContain(
      "unicode-bidi: isolate",
    );
  });

  it("STYLE-5, UI-17: the owner's rendered text has every rule of the rendered text of an answer", () => {
    const rendered = allRules(sheets).filter((rule) =>
      rule.selectors.some((part) => part.trim().startsWith('li[data-kind="agent"] ')),
    );
    expect(rendered.length).toBeGreaterThan(0);
    for (const rule of rendered) {
      const parts = rule.selectors.map((part) => part.trim());
      for (const part of parts.filter((one) => one.startsWith('li[data-kind="agent"] '))) {
        expect(parts, rule.selector).toContain(part.replace('"agent"', '"user"'));
      }
    }
    const pre = ruleFor(sheets, 'li[data-kind="user"] pre').toString();
    expect(pre).toContain("white-space: pre-wrap");
    expect(pre).toContain("overflow-wrap: anywhere");
  });

  it("UI-41: Trust and the confirmation of a free mode look different from what declines", () => {
    for (const [yes, no] of [
      ["trust-give", "trust-decline"],
      ["mode-confirm-yes", "mode-confirm-no"],
    ]) {
      expect(ruleFor(sheets, `[data-role="${yes}"]`).toString()).toContain("--cd-color-allow");
      expect(ruleFor(sheets, `[data-role="${no}"]`).toString()).toContain("--cd-color-reject");
    }
  });
});
