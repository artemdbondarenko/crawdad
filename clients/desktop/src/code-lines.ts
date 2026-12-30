import type { HighlightedPiece, Texts } from "@crawdad/shared";
import { examineCode, type CodePiece, type ExaminedCode } from "./invisible";
import { place, same, setText } from "./place";
import { mark } from "./widgets/marks";

/** How many lines of a folded block are in sight (`UI-48`). */
const FOLDED_LINES = 20;

/** The pieces of a code as nodes in an element; pieces that did not change stay on the page (`UI-49`). */
class ShownPieces {
  private shown: Array<{ piece: CodePiece; node: Node }> = [];

  constructor(
    readonly element: HTMLElement,
    private readonly texts: Texts,
  ) {}

  update(pieces: readonly CodePiece[]): void {
    this.shown = pieces.map((piece, index) => {
      const before = this.shown[index];
      if (before && same(before.piece, piece)) return before;
      if (
        before?.piece.kind === "text" &&
        piece.kind === "text" &&
        before.piece.token === piece.token
      ) {
        const text = before.node instanceof Text ? before.node : before.node.firstChild;
        if (text instanceof Text) setText(text, piece.text);
        return { piece, node: before.node };
      }
      return { piece, node: pieceNode(this.element.ownerDocument, this.texts, piece) };
    });
    place(
      this.element,
      this.shown.map(({ node }) => node),
    );
  }
}

/** A piece of code on the page: a mark, a text or a text in its colour. */
export function pieceNode(doc: Document, texts: Texts, piece: CodePiece): Node {
  if (piece.kind === "invisible") {
    const { name, count } = piece;
    const label = count === 1 ? `⟨${name}⟩` : `⟨${name} ×${texts.number(count)}⟩`;
    return mark(doc, "invisible", label);
  }
  const text = doc.createTextNode(piece.text);
  if (!piece.token) return text;
  const token = doc.createElement("span");
  token.dataset["token"] = piece.token;
  token.append(text);
  return token;
}

/**
 * The code itself: its text in the colours of its pieces (`UI-45`), with marks in place of what cannot be seen (`UI-46`). In a long block each line is an
 * element of its own, which the CSS numbers (`UI-51`): the numbers are no part of the page, so nobody copies them.
 * The lines that a folded block hides are together in an element of their own (`UI-48`).
 */
export class ShownCode {
  readonly element: HTMLElement;
  private readonly code: HTMLElement;
  private whole: ShownPieces | undefined;
  private lines: ShownPieces[] = [];
  private readonly rest: HTMLElement;

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
  ) {
    this.element = doc.createElement("pre");
    this.code = doc.createElement("code");
    this.element.append(this.code);
    this.rest = mark(doc, "code-rest", "");
  }

  update(
    text: string,
    numbered: boolean,
    highlighted: readonly HighlightedPiece[] = [],
  ): ExaminedCode {
    const examined = examineCode(text, highlighted);
    if (numbered) {
      this.whole = undefined;
      this.lines = linesOfPieces(examined.pieces).map((pieces, index) => {
        const line =
          this.lines[index] ?? new ShownPieces(mark(this.doc, "code-line", ""), this.texts);
        line.update(pieces);
        return line;
      });
      const elements = this.lines.map(({ element }) => element);
      place(this.rest, elements.slice(FOLDED_LINES));
      place(this.code, [...elements.slice(0, FOLDED_LINES), this.rest]);
    } else {
      this.lines = [];
      this.whole ??= new ShownPieces(this.code, this.texts);
      this.whole.update(examined.pieces);
    }
    return examined;
  }

  /** Hides all lines but the first ones, or shows them again. */
  fold(folded: boolean): void {
    this.rest.hidden = folded;
  }
}

/** The pieces of each line. A line break stays at the end of its line, so that the lines joined are the code. */
export function linesOfPieces(pieces: readonly CodePiece[]): CodePiece[][] {
  const lines: CodePiece[][] = [[]];
  for (const piece of pieces) {
    if (piece.kind !== "text") {
      lines.at(-1)?.push(piece);
      continue;
    }
    // Each part but the last one ends with its line break.
    for (const [index, text] of piece.text.split(/(?<=\n)/).entries()) {
      if (index > 0) lines.push([]);
      lines.at(-1)?.push({ ...piece, text });
    }
    if (piece.text.endsWith("\n")) lines.push([]);
  }
  return lines;
}
