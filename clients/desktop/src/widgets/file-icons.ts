import { languageOfFile, type ChangedFileEntry, type Texts } from "@crawdad/shared";
import { mark } from "./marks";

/** What the icon of a file says of its type (`VIEW-3`). */
export const FILE_TYPES = [
  "java",
  "javascript",
  "typescript",
  "python",
  "bash",
  "json",
  "yaml",
  "diff",
  "markdown",
  "picture",
  "settings",
  "link",
  "binary",
  "other",
] as const;

export type FileType = (typeof FILE_TYPES)[number];

/** Names of languages, the same in every language of the page. */
const NAMES: Partial<Record<FileType, string>> = {
  java: "Java",
  javascript: "JavaScript",
  typescript: "TypeScript",
  python: "Python",
  bash: "Bash",
  json: "JSON",
  yaml: "YAML",
  diff: "Diff",
  markdown: "Markdown",
};

/** The letters in the square; the other types have a drawing. */
const LETTERS: Partial<Record<FileType, string>> = {
  java: "J",
  javascript: "JS",
  typescript: "TS",
  python: "Py",
  bash: ">_",
  json: "{}",
  yaml: "Y",
  diff: "±",
  markdown: "M↓",
  binary: "01",
  other: "≡",
};

/** Lines, drawn in a square of 26 as the letters are. */
const DRAWINGS: Partial<Record<FileType, string>> = {
  picture: "M5.5 16.5l4-5 2.5 2.5 2-3 3.5 5.5zM8 6.8a.8.8 0 1 0 0 1.6.8.8 0 0 0 0-1.6z",
  settings:
    "M8.3 11.5a3.2 3.2 0 1 0 6.4 0 3.2 3.2 0 1 0-6.4 0zM11.5 5.5v2.8M11.5 14.7v2.8M5.5 11.5h2.8M14.7 11.5h2.8M7.3 7.3l1.9 1.9M13.8 13.8l1.9 1.9M15.7 7.3l-1.9 1.9M9.2 13.8l-1.9 1.9",
  link: "M7 16l9-9M9.5 7H16v6.5",
};

const CHANGE_SIGNS: Readonly<Record<ChangedFileEntry["change"], string>> = {
  new: "M5 2.2v5.6M2.2 5h5.6",
  changed: "M5 5v.1",
  deleted: "M2.2 5h5.6",
  renamed: "M2 5h5.8M5.6 2.8L7.8 5 5.6 7.2",
};

const PICTURES = /\.(png|jpe?g|gif|webp|avif|bmp|ico|svg|tiff?)$/;
const SETTINGS = /\.(toml|ini|cfg|conf|properties|env)$|^\.[^.]+$|^\.env\./;
const MARKDOWN = /\.(md|markdown)$/;

/** By the name of the file; what the content is decides only for a link and for a name that says nothing. */
export function fileType({ path, content }: Pick<ChangedFileEntry, "path" | "content">): FileType {
  if (content === "link") return "link";
  const name = path.slice(path.lastIndexOf("/") + 1).toLowerCase();
  if (PICTURES.test(name)) return "picture";
  if (MARKDOWN.test(name)) return "markdown";
  const language = languageOfFile(name).names[0];
  const known = FILE_TYPES.find((type) => type === language);
  if (known) return known;
  if (SETTINGS.test(name)) return "settings";
  return content === "binary" ? "binary" : "other";
}

/** The icon with the word for it, which a screen reader says; its colour comes from `data-file-type`. */
export function fileIcon(doc: Document, texts: Texts, type: FileType): HTMLElement {
  const svg = drawing(doc, 26);
  const square = shape(doc, "rect", { x: 1.5, y: 1.5, width: 20, height: 20, rx: 4 });
  const attributes = { "fill-opacity": 0.2, stroke: "currentColor", "stroke-width": 1.2 };
  for (const [name, value] of Object.entries(attributes)) square.setAttribute(name, String(value));
  square.setAttribute("fill", "currentColor");
  svg.append(square);
  const letters = LETTERS[type];
  if (letters !== undefined) {
    const size = letters.length > 1 ? 10 : 13;
    const text = shape(doc, "text", { x: 11.5, y: 15.8, "font-size": size });
    text.setAttribute("text-anchor", "middle");
    text.setAttribute("fill", "currentColor");
    text.textContent = letters;
    svg.append(text);
  } else {
    svg.append(line(doc, DRAWINGS[type] ?? "", 1.6));
  }
  const icon = sayingPicture(doc, "file-icon", wordFor(texts, type), svg);
  icon.dataset["fileType"] = type;
  return icon;
}

/** What happened to the file, for the corner of its icon; the colour comes from `data-change` around it. */
export function changeMark(
  doc: Document,
  texts: Texts,
  change: ChangedFileEntry["change"],
): HTMLElement {
  const svg = drawing(doc, 10);
  const circle = shape(doc, "circle", { cx: 5, cy: 5, r: 5 });
  circle.setAttribute("fill", "currentColor");
  const sign = line(doc, CHANGE_SIGNS[change], change === "changed" ? 3.6 : 1.6);
  // The colour of the page, so that it is read on the circle.
  sign.dataset["role"] = "change-sign";
  svg.append(circle, sign);
  return sayingPicture(doc, "change-mark", texts.say(`changes.kind.${change}`), svg);
}

function wordFor(texts: Texts, type: FileType): string {
  switch (type) {
    case "picture":
    case "settings":
    case "link":
    case "binary":
    case "other":
      return texts.say(`changes.type.${type}`);
    default:
      return NAMES[type] ?? "";
  }
}

function sayingPicture(doc: Document, role: string, word: string, svg: SVGElement): HTMLElement {
  const element = mark(doc, role, "");
  element.setAttribute("role", "img");
  element.setAttribute("aria-label", word);
  element.append(svg);
  return element;
}

const SVG = "http://www.w3.org/2000/svg";

function drawing(doc: Document, side: number): SVGSVGElement {
  const svg = doc.createElementNS(SVG, "svg");
  svg.setAttribute("viewBox", `0 0 ${side} ${side}`);
  svg.setAttribute("aria-hidden", "true");
  return svg;
}

function line(doc: Document, path: string, width: number): SVGPathElement {
  const drawn = doc.createElementNS(SVG, "path");
  drawn.setAttribute("d", path);
  drawn.setAttribute("fill", "none");
  drawn.setAttribute("stroke", "currentColor");
  drawn.setAttribute("stroke-width", String(width));
  drawn.setAttribute("stroke-linecap", "round");
  drawn.setAttribute("stroke-linejoin", "round");
  return drawn;
}

function shape(
  doc: Document,
  name: "rect" | "circle" | "text",
  attributes: Readonly<Record<string, number>>,
): SVGElement {
  const element = doc.createElementNS(SVG, name);
  for (const [key, value] of Object.entries(attributes)) element.setAttribute(key, String(value));
  return element;
}
