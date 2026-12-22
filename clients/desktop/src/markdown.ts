import type { MarkdownBlock, MarkdownInline } from "@crawdad/shared";
import { examineCode, type CodePiece } from "./invisible";
import { place, same, setText } from "./place";
import { mark } from "./widgets/marks";

/** A block on the page, and what of it can change in place. */
interface ShownBlock {
  block: MarkdownBlock;
  readonly element: HTMLElement;
  /** The blocks inside a quote, or inside each item of a list. */
  readonly inside: ShownItem[];
  readonly code?: ShownCode;
}

interface ShownItem {
  readonly element: HTMLElement;
  readonly blocks: ShownBlocks;
}

/**
 * The blocks of a parsed text on the page. A new tree of the same text, as an answer grows, changes only what is
 * different in it (`UI-49`): an equal block is not touched, a quote, a list and a block of code change inside, and
 * any other block is built anew.
 */
export class ShownBlocks {
  private shown: ShownBlock[] = [];

  constructor(private readonly doc: Document) {}

  /** The elements of the blocks, in order; the caller puts them on the page. */
  get nodes(): Node[] {
    return this.shown.map(({ element }) => element);
  }

  update(blocks: readonly MarkdownBlock[]): void {
    this.shown = blocks.map((block, index) => {
      const before = this.shown[index];
      if (before && (same(before.block, block) || this.changed(before, block))) return before;
      return this.build(block);
    });
  }

  /** Changes a block in place, when it is still the same kind of block. */
  private changed(shown: ShownBlock, block: MarkdownBlock): boolean {
    const before = shown.block;
    if (block.kind === "code" && shown.code) {
      shown.code.update(block.text);
    } else if (block.kind === "quote" && before.kind === "quote") {
      this.fill(shown, [block.children]);
    } else if (
      block.kind === "list" &&
      before.kind === "list" &&
      block.ordered === before.ordered &&
      block.start === before.start
    ) {
      this.fill(shown, block.items);
    } else {
      return false;
    }
    shown.block = block;
    return true;
  }

  private build(block: MarkdownBlock): ShownBlock {
    const doc = this.doc;
    if (block.kind === "code") {
      const pre = doc.createElement("pre");
      const code = doc.createElement("code");
      const shown = new ShownCode(code);
      shown.update(block.text);
      pre.append(code);
      return { block, element: pre, inside: [], code: shown };
    }
    const shown: ShownBlock = { block, element: blockElement(doc, block), inside: [] };
    if (block.kind === "quote") this.fill(shown, [block.children]);
    if (block.kind === "list") this.fill(shown, block.items);
    return shown;
  }

  /** Puts the blocks of a quote into it, or those of each item of a list into its item. */
  private fill({ block, element, inside }: ShownBlock, parts: readonly MarkdownBlock[][]): void {
    inside.length = Math.min(inside.length, parts.length);
    parts.forEach((blocks, index) => {
      const item = (inside[index] ??= {
        element: block.kind === "list" ? this.doc.createElement("li") : element,
        blocks: new ShownBlocks(this.doc),
      });
      item.blocks.update(blocks);
      place(item.element, item.blocks.nodes);
    });
    if (block.kind === "list")
      place(
        element,
        inside.map((item) => item.element),
      );
  }
}

/** The content of a block of code: its text, with marks in place of what cannot be seen (`UI-46`). */
class ShownCode {
  private shown: Array<{ piece: CodePiece; node: Node }> = [];

  constructor(private readonly element: HTMLElement) {}

  update(code: string): void {
    this.shown = examineCode(code).pieces.map((piece, index) => {
      const before = this.shown[index];
      if (before && same(before.piece, piece)) return before;
      if (before?.node instanceof Text && piece.kind === "text") {
        setText(before.node, piece.text);
        return { piece, node: before.node };
      }
      return { piece, node: this.build(piece) };
    });
    place(
      this.element,
      this.shown.map(({ node }) => node),
    );
  }

  private build(piece: CodePiece): Node {
    const doc = this.element.ownerDocument;
    return piece.kind === "text"
      ? doc.createTextNode(piece.text)
      : mark(doc, "invisible", piece.label);
  }
}

/**
 * A parsed answer as elements of the page (`STYLE-5`): built one by one, never from a string of HTML
 * (`MD-16`). The elements carry no class and no style, so their look is the style's alone; a link has only
 * what makes it open in a new tab without access to the page, and its address follows it as text (`MD-10`).
 * A mark of invisible characters in code carries the hook of `STYLE-4`.
 */
export function answerNodes(doc: Document, blocks: readonly MarkdownBlock[]): Node[] {
  const shown = new ShownBlocks(doc);
  shown.update(blocks);
  return shown.nodes;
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
