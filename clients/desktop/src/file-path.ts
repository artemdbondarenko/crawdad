import { pathName, type ChangedFileEntry, type Texts } from "@crawdad/shared";
import { pieceNode } from "./code-lines";
import { examineCode, type CodePiece } from "./invisible";
import { mark, phraseNodes } from "./widgets/marks";

/** What of a long name stays in sight however little room there is, and the length from which a name is long. */
const TAIL = 12;
const LONG = 2 * TAIL;

/** A backslash, or a byte that is not UTF-8, as `pathName` writes them. */
const ESCAPED = /(\\\\|\\x[0-9a-f]{2})/i;

/**
 * The pieces of a path or a part of it, written as `pathName` does (`VIEW-5`): text, and marks in place of what cannot
 * be seen. Tabs and line breaks are marks too, unlike in code.
 */
export function pathPieces(name: string): CodePiece[] {
  const pieces: CodePiece[] = [];
  const addText = (text: string): void => {
    const last = pieces.at(-1);
    if (last?.kind === "text") last.text += text;
    else if (text) pieces.push({ kind: "text", text });
  };
  for (const part of name.split(ESCAPED)) {
    if (part === "\\\\") addText("\\");
    else if (ESCAPED.test(part))
      pieces.push({ kind: "invisible", name: `0x${part.slice(2).toUpperCase()}`, count: 1 });
    else {
      for (const piece of examineCode(part).pieces) {
        if (piece.kind === "invisible") pieces.push(piece);
        else for (const text of piece.text.split(/([\t\n])/)) addTextOrMark(text);
      }
    }
  }
  return pieces;

  function addTextOrMark(text: string): void {
    if (text === "\t") pieces.push({ kind: "invisible", name: "U+0009", count: 1 });
    else if (text === "\n") pieces.push({ kind: "invisible", name: "U+000A", count: 1 });
    else addText(text);
  }
}

/** The path whole, as nodes. */
export function pathNodes(doc: Document, texts: Texts, name: string): Node[] {
  return pathPieces(name).map((piece) => pieceNode(doc, texts, piece));
}

/** The line with the path a renamed file had before; undefined for any other file. */
export function oldPathLine(
  doc: Document,
  texts: Texts,
  { old_path: old, escaped }: ChangedFileEntry,
): HTMLElement | undefined {
  if (old === undefined) return undefined;
  const line = mark(doc, "old-path", "");
  const path = pathNodes(doc, texts, pathName({ path: old, ...(escaped && { escaped }) }));
  line.append(...phraseNodes(doc, texts.compose("changes.old_path", { path })));
  return line;
}

/** A name in one line. The CSS shortens a long one in the middle: its beginning gives way, its end does not. */
export function nameLine(doc: Document, texts: Texts, name: string): HTMLElement {
  const line = mark(doc, "file-name", "");
  line.lang = "";
  const nodes = (pieces: readonly CodePiece[]) => pieces.map((one) => pieceNode(doc, texts, one));
  const pieces = pathPieces(name);
  const start = mark(doc, "file-name-start", "");
  line.append(start);
  if (lengthOf(pieces) < LONG) {
    start.append(...nodes(pieces));
    return line;
  }
  const [before, after] = cutTail(pieces);
  const end = mark(doc, "file-name-end", "");
  start.append(...nodes(before));
  end.append(...nodes(after));
  line.append(end);
  return line;
}

/** In code points; a mark counts as one. */
function lengthOf(pieces: readonly CodePiece[]): number {
  return pieces.reduce(
    (sum, piece) => sum + (piece.kind === "text" ? Array.from(piece.text).length : 1),
    0,
  );
}

function cutTail(pieces: readonly CodePiece[]): [CodePiece[], CodePiece[]] {
  const before = [...pieces];
  const after: CodePiece[] = [];
  let left = TAIL;
  while (left > 0) {
    const last = before.pop();
    if (!last) break;
    if (last.kind === "text") {
      const points = Array.from(last.text);
      if (points.length > left) {
        before.push({ kind: "text", text: points.slice(0, -left).join("") });
        last.text = points.slice(-left).join("");
      }
      left -= points.length;
    } else {
      left--;
    }
    after.unshift(last);
  }
  return [before, after];
}
