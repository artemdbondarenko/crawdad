import type { Texts } from "@crawdad/shared";
import { markText, titlePieces, type Piece } from "../details";

/** A piece of text the client adds, told from the text around it by its role. */
export function mark(doc: Document, role: string, text: string): HTMLSpanElement {
  const span = doc.createElement("span");
  span.dataset["role"] = role;
  span.textContent = text;
  return span;
}

/** What `texts.compose` gave, on the page: words as text, and the nodes of each value in its place. */
export function phraseNodes(doc: Document, parts: readonly (string | readonly Node[])[]): Node[] {
  return parts.flatMap((part) => (typeof part === "string" ? [doc.createTextNode(part)] : part));
}

/** A name from outside, such as a title or a label, as text with its direction characters as marks. */
export function nameNodes(doc: Document, texts: Texts, name: string): Node[] {
  return pieceNodes(doc, texts, titlePieces(name));
}

/** Text pieces as text nodes, marks as elements of their own, so the agent cannot send a mark. */
export function pieceNodes(doc: Document, texts: Texts, pieces: readonly Piece[]): Node[] {
  return pieces.map((piece) => {
    if (piece.kind === "text") return doc.createTextNode(piece.text);
    const element = mark(
      doc,
      piece.kind === "direction" ? "direction" : "collapsed",
      markText(texts, piece),
    );
    if (piece.kind !== "direction") element.dataset["run"] = piece.kind;
    return element;
  });
}
