import { markText, type Piece } from "../details";

/** A piece of text the client adds, told from the text around it by its role. */
export function mark(doc: Document, role: string, text: string): HTMLSpanElement {
  const span = doc.createElement("span");
  span.dataset["role"] = role;
  span.textContent = text;
  return span;
}

/** Text pieces as text nodes, marks as elements of their own, so the agent cannot send a mark. */
export function pieceNodes(doc: Document, pieces: readonly Piece[]): Node[] {
  return pieces.map((piece) => {
    if (piece.kind === "text") return doc.createTextNode(piece.text);
    const element = mark(
      doc,
      piece.kind === "direction" ? "direction" : "collapsed",
      markText(piece),
    );
    if (piece.kind !== "direction") element.dataset["run"] = piece.kind;
    return element;
  });
}
