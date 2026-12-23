import type { CodeBlock, MarkdownBlock, MarkdownInline } from "@crawdad/shared";
import { ShownCodeBlock, type CodeTools, type TextEnd } from "./code-block";
import { ShownCode } from "./code-lines";
import { TextWork } from "./highlighter";
import { place, same } from "./place";

/** Blocks of code after this many of one text have no header (`UI-43`). */
const MAX_HEADERS = 200;

/** A block on the page, and what of it can change in place. */
interface ShownBlock {
  block: MarkdownBlock;
  readonly element: HTMLElement;
  /** The blocks inside a quote, or inside each item of a list. */
  readonly inside: ShownItem[];
  readonly code?: ShownCodeBlock;
}

interface ShownItem {
  readonly element: HTMLElement;
  readonly blocks: ShownBlocks;
}

/** What the blocks of a text need to know of the rest of it. */
interface Around {
  readonly end: TextEnd;
  /** The blocks of code that come after the last one with a header. */
  readonly bare: ReadonlySet<CodeBlock>;
  readonly work: TextWork;
}

/**
 * A parsed text on the page, as elements built one by one, never from a string of HTML (`MD-16`). They carry no
 * class and no style, so their look is the style's alone (`STYLE-5`); a link has only what makes it open in a new tab
 * without access to the page, and its address follows it as text (`MD-10`). A block of code has the hooks of `STYLE-4`.
 *
 * A new tree of the same text, as an answer grows, changes only what is different in it (`UI-49`): an equal block
 * is not touched, a quote, a list and a block of code change inside, and any other block is built anew.
 */
export class ShownBlocks {
  private shown: ShownBlock[] = [];
  private end: TextEnd | undefined;
  private readonly work = new TextWork();

  constructor(
    private readonly doc: Document,
    private readonly tools: CodeTools,
  ) {}

  /** The elements of the blocks, in order; the caller puts them on the page. */
  get nodes(): Node[] {
    return this.shown.map(({ element }) => element);
  }

  /** Shows the tree of a text that was shown before and only grew. */
  update(blocks: readonly MarkdownBlock[], end: TextEnd): void {
    const bare = new Set(codeBlocks(blocks).slice(MAX_HEADERS));
    this.show(blocks, { end, bare, work: this.work });
  }

  private show(blocks: readonly MarkdownBlock[], around: Around): void {
    const sameEnd = around.end === this.end;
    this.end = around.end;
    this.shown = blocks.map((block, index) => {
      const before = this.shown[index];
      if (!before) return this.build(block, around);
      const equal = same(before.block, block);
      if ((equal && sameEnd) || this.changed(before, block, around) || equal) return before;
      return this.build(block, around);
    });
  }

  /** Changes a block in place, when it is still the same kind of block. */
  private changed(shown: ShownBlock, block: MarkdownBlock, around: Around): boolean {
    const before = shown.block;
    if (block.kind === "code" && shown.code) {
      shown.code.update(block, around.end);
    } else if (block.kind === "quote" && before.kind === "quote") {
      this.fill(shown, [block.children], around);
    } else if (
      block.kind === "list" &&
      before.kind === "list" &&
      block.ordered === before.ordered &&
      block.start === before.start
    ) {
      this.fill(shown, block.items, around);
    } else {
      return false;
    }
    shown.block = block;
    return true;
  }

  private build(block: MarkdownBlock, around: Around): ShownBlock {
    const doc = this.doc;
    if (block.kind === "code") {
      if (around.bare.has(block)) {
        const code = new ShownCode(doc, this.tools.texts);
        code.update(block.text, false);
        return { block, element: code.element, inside: [] };
      }
      const code = new ShownCodeBlock(doc, this.tools, around.work);
      code.update(block, around.end);
      return { block, element: code.element, inside: [], code };
    }
    const shown: ShownBlock = { block, element: blockElement(doc, block), inside: [] };
    if (block.kind === "quote") this.fill(shown, [block.children], around);
    if (block.kind === "list") this.fill(shown, block.items, around);
    return shown;
  }

  /** Puts the blocks of a quote into it, or those of each item of a list into its item. */
  private fill(
    { block, element, inside }: ShownBlock,
    parts: readonly MarkdownBlock[][],
    around: Around,
  ): void {
    inside.length = Math.min(inside.length, parts.length);
    parts.forEach((blocks, index) => {
      const item = (inside[index] ??= {
        element: block.kind === "list" ? this.doc.createElement("li") : element,
        blocks: new ShownBlocks(this.doc, this.tools),
      });
      item.blocks.show(blocks, around);
      place(item.element, item.blocks.nodes);
    });
    if (block.kind === "list")
      place(
        element,
        inside.map((item) => item.element),
      );
  }
}

/** The blocks of code of a text, wherever they are, in order. */
function codeBlocks(blocks: readonly MarkdownBlock[]): CodeBlock[] {
  return blocks.flatMap((block) => {
    if (block.kind === "code") return [block];
    if (block.kind === "quote") return codeBlocks(block.children);
    return block.kind === "list" ? block.items.flatMap(codeBlocks) : [];
  });
}

/** The element of a block; that of a quote or a list is still empty. */
function blockElement(doc: Document, block: Exclude<MarkdownBlock, { kind: "code" }>): HTMLElement {
  switch (block.kind) {
    case "paragraph":
      return withChildren(doc.createElement("p"), inlineNodes(doc, block.children));
    case "heading":
      return withChildren(doc.createElement(`h${block.level}`), inlineNodes(doc, block.children));
    case "quote":
      return doc.createElement("blockquote");
    case "list": {
      const list = doc.createElement(block.ordered ? "ol" : "ul");
      if (block.ordered && block.start !== 1) list.setAttribute("start", String(block.start));
      return list;
    }
  }
}

function inlineNodes(doc: Document, inlines: readonly MarkdownInline[]): Node[] {
  return inlines.flatMap((inline): Node[] => {
    switch (inline.kind) {
      case "text":
        return [doc.createTextNode(inline.text)];
      case "code": {
        const code = doc.createElement("code");
        code.textContent = inline.text;
        return [code];
      }
      case "emphasis":
        return [withChildren(doc.createElement("em"), inlineNodes(doc, inline.children))];
      case "strong":
        return [withChildren(doc.createElement("strong"), inlineNodes(doc, inline.children))];
      case "link": {
        const link = withChildren(doc.createElement("a"), inlineNodes(doc, inline.children));
        link.setAttribute("href", inline.href);
        link.setAttribute("target", "_blank");
        link.setAttribute("rel", "noopener noreferrer");
        return [link, doc.createTextNode(` (${inline.href})`)];
      }
    }
  });
}

function withChildren<T extends HTMLElement>(element: T, children: readonly Node[]): T {
  element.append(...children);
  return element;
}
