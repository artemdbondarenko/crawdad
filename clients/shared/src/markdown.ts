import { Marked, type Token, type Tokens } from "marked";

/**
 * The Markdown of answers (`specs/markdown.md`): text and version in, a tree of the dialect out. `marked`
 * only splits the text into tokens; what becomes a construct is decided here, and every token the dialect
 * does not hold is its source text (`MD-4`). Nothing here knows the page or the place of the text in an answer.
 */

/** The versions of the dialect this client renders (`MD-20`). */
export const MARKDOWN_VERSIONS: readonly string[] = ["1.0"];

/** The longest answer that is rendered, in bytes of UTF-8 (`MD-15`). */
const MAX_BYTES = 262_144;

/** How deep quotes and list items nest, counted together (`MD-13`). */
const MAX_DEPTH = 8;

export type MarkdownInline =
  | { kind: "text"; text: string }
  | { kind: "code"; text: string }
  | { kind: "emphasis" | "strong"; children: MarkdownInline[] }
  /** `href` is the serialized address, the one shown and the one opened (`MD-10`). */
  | { kind: "link"; href: string; children: MarkdownInline[] };

/** A fenced block of code (`MD-7`). */
export interface CodeBlock {
  kind: "code";
  /** The lines, joined; it ends with a line break only when the last line is blank, `"\n"` being one blank line. */
  text: string;
  /** The first word of the info string as it is written; what else stands there is not kept. */
  language?: string;
  /** Whether its closing fence is there. */
  closed: boolean;
  /**
   * Whether no more text can change it: its closing fence has its line break, or something else follows. The end
   * of the answer ends it too, which only the caller knows.
   */
  ended: boolean;
}

export type MarkdownBlock =
  | { kind: "paragraph"; children: MarkdownInline[] }
  | { kind: "heading"; level: 1 | 2 | 3 | 4 | 5 | 6; children: MarkdownInline[] }
  | CodeBlock
  | { kind: "quote"; children: MarkdownBlock[] }
  | { kind: "list"; ordered: boolean; start: number; items: MarkdownBlock[][] };

/** A line that begins a block of the dialect, and so ends a paragraph before it (`MD-2`). */
const STARTS_BLOCK = / {0,3}(?:#{1,6}(?:[ \t]|$)|>|`{3,}|~{3,}|[-+*][ \t]|1[.)][ \t])/y;

/** A paragraph: its first line and every line after it that is not blank and begins no block. */
function paragraphAt(src: string): string | undefined {
  const lines = src.split("\n");
  if (!lines[0]?.trim()) return undefined;
  let end = 1;
  for (; end < lines.length; end++) {
    const line = lines[end] ?? "";
    STARTS_BLOCK.lastIndex = 0;
    if (!line.trim() || STARTS_BLOCK.test(line)) break;
  }
  return lines.slice(0, end).join("\n");
}

const none = (): undefined => undefined;

/** The lexer, with every rule turned off whose construct the dialect does not hold (`MD-2`, `MD-3`). */
const marked = new Marked({
  gfm: false,
  tokenizer: {
    code: none,
    html: none,
    def: none,
    hr: none,
    lheading: none,
    table: none,
    br: none,
    reflink: none,
    autolink: none,
    url: none,
    // Ours keeps the spaces at the start of every line, which CommonMark drops (`MD-5`).
    paragraph(src: string): Tokens.Paragraph | undefined {
      const raw = paragraphAt(src);
      if (raw === undefined) return undefined;
      return { type: "paragraph", raw, text: raw, tokens: this.lexer.inline(raw) };
    },
  },
});

/** Whether an answer is too long to be rendered (`MD-15`). */
export function isTooLong(text: string): boolean {
  return new TextEncoder().encode(text).length > MAX_BYTES;
}

/**
 * The tree of an answer, or `undefined` when it is shown as text: a version this client does not render
 * (`MD-20`) or a text longer than `MD-15` allows.
 */
export function parseAnswer(
  text: string,
  version: string | undefined,
): MarkdownBlock[] | undefined {
  if (version === undefined || !MARKDOWN_VERSIONS.includes(version)) return undefined;
  if (isTooLong(text)) return undefined;
  try {
    const tree = blocks(marked.lexer(text), 0);
    const last = lastBlock(tree);
    // A fence without a line break may still get longer, or turn out to be a line of the code.
    if (last?.kind === "code") last.ended = last.closed && /[\n\r]$/.test(text);
    return tree;
  } catch {
    // Text that the lexer cannot take, such as nesting too deep for the stack, is shown as it is.
    return undefined;
  }
}

/** The block at the very end of the text, inside the quotes and lists that end there. */
function lastBlock(tree: readonly MarkdownBlock[]): MarkdownBlock | undefined {
  const last = tree.at(-1);
  const inside =
    last?.kind === "quote" ? last.children : last?.kind === "list" ? last.items.at(-1) : undefined;
  return inside?.length ? lastBlock(inside) : last;
}

/** A destination as the address of a link, serialized, or `undefined` when it stays text (`MD-9`). */
export function webAddress(destination: string): string | undefined {
  if (!/^https?:\/\/[^/\\]/i.test(destination)) return undefined;
  for (const char of destination) {
    const code = char.codePointAt(0) ?? 0;
    if (char === "\\" || char === " " || code < 0x20 || code === 0x7f) return undefined;
  }
  let url: URL;
  try {
    url = new URL(destination);
  } catch {
    return undefined;
  }
  const web = url.protocol === "http:" || url.protocol === "https:";
  return web && url.username === "" && url.password === "" && url.host !== ""
    ? url.href
    : undefined;
}

function blocks(tokens: readonly Token[], depth: number): MarkdownBlock[] {
  return tokens.flatMap((token): MarkdownBlock[] => {
    switch (token.type) {
      case "space":
        return [];
      case "paragraph":
      case "text":
        return [{ kind: "paragraph", children: inlines(token.tokens ?? [], token.raw) }];
      case "heading":
        return [
          { kind: "heading", level: token.depth, children: inlines(token.tokens ?? [], token.raw) },
        ];
      case "code":
        return [codeBlock(token as Tokens.Code)];
      case "blockquote":
        if (depth >= MAX_DEPTH) return [textBlock(token.raw)];
        return [{ kind: "quote", children: blocks(token.tokens ?? [], depth + 1) }];
      case "list": {
        if (depth >= MAX_DEPTH) return [textBlock(token.raw)];
        const list = token as Tokens.List;
        const start = typeof list.start === "number" ? list.start : 1;
        const items = list.items.map((item) => blocks(item.tokens, depth + 1));
        return [{ kind: "list", ordered: list.ordered, start, items }];
      }
      default:
        return [textBlock(token.raw)];
    }
  });
}

/** `ended` is right for every block but the last one of the text, which `parseAnswer` corrects. */
function codeBlock({ raw, text, lang = "" }: Tokens.Code): CodeBlock {
  const [language] = /[^\p{White_Space}]+/u.exec(lang) ?? [];
  const lines = raw.replace(/\n+$/, "").split("\n");
  const fence = /^ {0,3}(`+|~+)/.exec(lines[0] ?? "")?.[1] ?? "";
  // The same line that `marked` takes for the closing fence.
  const [, closing = ""] = /^ {0,3}([`~]+) *$/.exec(lines.at(-1) ?? "") ?? [];
  const closed = lines.length > 1 && closing.startsWith(fence);
  return { kind: "code", text, ...(language && { language }), closed, ended: true };
}

/** The marker that would open a level past the limit is text; what follows it is read as a paragraph (`MD-13`). */
function textBlock(raw: string): MarkdownBlock {
  const source = raw.replace(/\n+$/, "");
  return {
    kind: "paragraph",
    children: inlines(marked.Lexer.lexInline(source, marked.defaults), source),
  };
}

/** Joins the parts of a line that a block token split; an empty token list is the raw text itself. */
function inlines(tokens: readonly Token[], raw: string): MarkdownInline[] {
  if (tokens.length === 0) return raw.trim() ? [{ kind: "text", text: raw }] : [];
  return tokens.flatMap((token): MarkdownInline[] => {
    switch (token.type) {
      case "text":
        return token.tokens?.length
          ? inlines(token.tokens, token.raw)
          : [{ kind: "text", text: token.raw }];
      case "escape":
        return [{ kind: "text", text: token.raw.slice(1) }];
      case "codespan":
        return [{ kind: "code", text: token.text }];
      case "em":
        return [{ kind: "emphasis", children: inlines(token.tokens ?? [], token.raw) }];
      case "strong":
        return [{ kind: "strong", children: inlines(token.tokens ?? [], token.raw) }];
      case "link": {
        const href = linkAddress(token as Tokens.Link);
        if (href === undefined) return [{ kind: "text", text: token.raw }];
        return [{ kind: "link", href, children: inlines(token.tokens ?? [], token.raw) }];
      }
      default:
        // An image, raw HTML and anything else: as written (`MD-4`).
        return [{ kind: "text", text: token.raw }];
    }
  });
}

/** The address of an inline link the dialect holds: no angle brackets, no title, a web address (`MD-8`). */
function linkAddress(link: Tokens.Link): string | undefined {
  const destination = link.raw.slice(link.raw.lastIndexOf("](") + 2, -1).trim();
  if (destination.startsWith("<") || /\s/.test(destination)) return undefined;
  return webAddress(link.href);
}
