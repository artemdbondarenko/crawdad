// Reads the CSS of the page for tests. The page loads its sheets as files (HTTP-4) and jsdom does not
// apply them, so tests parse the text with postcss and look rules up by selector, inside any @layer.
import { readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import postcss, { type AtRule, type Root, type Rule } from "postcss";

/** One parsed file and the layer its `@import` put it in, if any. */
export interface Sheet {
  readonly file: string;
  readonly root: Root;
  readonly layer: string | undefined;
}

const importLayers = new WeakMap<Root, string>();

/** The target and the layer of an `@import`: `"x.css" layer(name)` or `url("x.css") layer(name)`. */
export function parseImport(params: string): { url: string; layer: string | undefined } {
  const match = /^(?:url\(\s*)?(["'])(.+?)\1\s*\)?\s*(?:layer\(\s*([^)\s]+)\s*\))?/.exec(
    params.trim(),
  );
  if (!match?.[2]) throw new Error(`cannot read @import ${params}`);
  return { url: match[2], layer: match[3] };
}

/**
 * The file `entry` and, depth-first in the order of the cascade, every file it imports by a relative
 * URL. A file imported with `layer(name)` gets that layer, nested in the layer of the importing file.
 */
export function loadSheets(entry: string, layer?: string, site?: string): Sheet[] {
  const root = postcss.parse(readFileSync(entry, "utf8"), { from: entry });
  if (layer !== undefined) importLayers.set(root, layer);
  const sheets: Sheet[] = [{ file: entry, root, layer }];
  root.walkAtRules("import", (rule) => {
    const target = parseImport(rule.params);
    const fromSite = site !== undefined && /^\/[^/]/.test(target.url);
    if (/^[a-z]+:|^\//i.test(target.url) && !fromSite) {
      throw new Error(`${entry} imports ${target.url}, which is not a relative path`);
    }
    const nested = joinLayers(layer, target.layer);
    const file = fromSite ? join(site, target.url) : resolve(dirname(entry), target.url);
    sheets.push(...loadSheets(file, nested, site));
  });
  return sheets;
}

const desktop = resolve(import.meta.dirname, "..");

/** The folder whose files the page gets at `/` as they are, such as `/ui/` and `/assets/ui.css`. */
export const PUBLIC = join(desktop, "public");

/**
 * Every sheet of the page in the order of its `<link>`s: the built entry `src/css/page.css`, then
 * `/assets/ui.css` with the package `default` it imports from `/ui/`.
 */
export function loadPage(): Sheet[] {
  return [
    ...loadSheets(join(desktop, "src", "css", "page.css")),
    ...loadSheets(join(PUBLIC, "assets", "ui.css"), undefined, PUBLIC),
  ];
}

/** The rule whose selector list contains `selector` exactly; the last one when there are several. */
export function ruleFor(sheets: readonly Sheet[], selector: string): Rule {
  let found: Rule | undefined;
  for (const sheet of sheets) {
    sheet.root.walkRules((rule) => {
      if (rule.selectors.map((part) => part.trim()).includes(selector)) found = rule;
    });
  }
  if (!found) throw new Error(`the page CSS has no rule for ${selector}`);
  return found;
}

/** Every rule of the sheets, outside `@keyframes`. */
export function allRules(sheets: readonly Sheet[]): Rule[] {
  const rules: Rule[] = [];
  for (const sheet of sheets) {
    sheet.root.walkRules((rule) => {
      const parent = rule.parent;
      if (!(parent?.type === "atrule" && /keyframes$/i.test((parent as AtRule).name))) {
        rules.push(rule);
      }
    });
  }
  return rules;
}

/** The declarations of a rule as `property: value;` lines, for matching with regular expressions. */
export function declarationsOf(rule: Rule): string {
  const lines: string[] = [];
  rule.each((node) => {
    if (node.type === "decl") lines.push(`${node.prop}: ${node.value};`);
  });
  return lines.join("\n");
}

/**
 * The cascade layer of a rule, such as `widgets` or `theme`: the layer of the import that brought its
 * file in, then every `@layer name { … }` around it. `undefined` when the rule is in no layer.
 */
export function layerOf(rule: Rule): string | undefined {
  const names: string[] = [];
  let node = rule.parent;
  while (node && node.type !== "root") {
    if (node.type === "atrule" && (node as AtRule).name.toLowerCase() === "layer") {
      names.unshift((node as AtRule).params.trim());
    }
    node = node.parent;
  }
  const outer = node?.type === "root" ? importLayers.get(node as Root) : undefined;
  return names.reduce<string | undefined>((layer, name) => joinLayers(layer, name), outer);
}

function joinLayers(outer: string | undefined, inner: string | undefined): string | undefined {
  if (inner === undefined) return outer;
  return outer === undefined ? inner : `${outer}.${inner}`;
}
