import type { Texts } from "@crawdad/shared";

/**
 * How the client shows the title and the details of a request so that they cannot hide part of a
 * command (`UI-12`): runs of line breaks and of blank characters become marks, characters that change
 * the direction of text become named marks, and the size is counted in code points.
 */

/** One piece of shown text: plain text, or a mark that stands for characters not shown as they are. */
export type Piece =
  | { kind: "text"; text: string }
  | { kind: "breaks"; count: number }
  | { kind: "blanks"; count: number }
  | { kind: "direction"; name: string };

/** The size of the details as `UI-12` counts it: line breaks plus one, and Unicode code points. */
export interface Size {
  lines: number;
  characters: number;
}

/** The line the service adds to details it cut (`MSG-16`); only at the very end is it a mark,
 * and the page says it in its own language. */
export const CUT_LINE = "[The rest of the details was cut.]";

/** Runs at least this long become a mark. */
export const BREAKS_RUN = 3;
export const BLANKS_RUN = 32;

/** The characters that change the direction of text, and what they are called. */
export const DIRECTION_NAMES: Readonly<Record<string, string>> = {
  "\u202a": "LRE",
  "\u202b": "RLE",
  "\u202c": "PDF",
  "\u202d": "LRO",
  "\u202e": "RLO",
  "\u2066": "LRI",
  "\u2067": "RLI",
  "\u2068": "FSI",
  "\u2069": "PDI",
  "\u200e": "LRM",
  "\u200f": "RLM",
  "\u061c": "ALM",
};

/** Every mandatory line break; CR LF is taken as one before this is asked. */
const LINE_BREAK = /^[\n\r\v\f\u0085\u2028\u2029]$/u;

/** Characters that count as visible in Unicode and still show as blank. */
export const SHOWN_AS_BLANK = "\u2800\u3164\uffa0\u115f\u1160";

/** White space, invisible characters and letters that show as blank. */
const BLANK = new RegExp(
  `^[\\p{White_Space}\\p{Default_Ignorable_Code_Point}${SHOWN_AS_BLANK}]$`,
  "u",
);

type Token =
  { kind: "break" | "blank" | "other"; text: string } | { kind: "direction"; text: string };

function tokens(text: string): Token[] {
  const result: Token[] = [];
  const points = Array.from(text);
  for (let i = 0; i < points.length; i++) {
    const point = points[i] ?? "";
    if (point === "\r" && points[i + 1] === "\n") {
      result.push({ kind: "break", text: "\r\n" });
      i++;
    } else if (point in DIRECTION_NAMES) {
      result.push({ kind: "direction", text: point });
    } else if (LINE_BREAK.test(point)) {
      result.push({ kind: "break", text: point });
    } else if (BLANK.test(point)) {
      result.push({ kind: "blank", text: point });
    } else {
      result.push({ kind: "other", text: point });
    }
  }
  return result;
}

/** The size of `text`: its line breaks plus one, and its code points. */
export function sizeOf(text: string): Size {
  const breaks = tokens(text).filter((token) => token.kind === "break").length;
  return { lines: breaks + 1, characters: Array.from(text).length };
}

/**
 * Splits details into pieces: three or more line breaks with only blank characters between them become
 * one `breaks` mark, 32 or more blank characters within a line one `blanks` mark, and each direction
 * character a `direction` mark. Everything else stays text, as sent.
 */
export function detailsPieces(text: string): Piece[] {
  const all = tokens(text);
  const pieces: Piece[] = [];
  const addText = (part: string): void => {
    const last = pieces.at(-1);
    if (last?.kind === "text") last.text += part;
    else pieces.push({ kind: "text", text: part });
  };
  let i = 0;
  while (i < all.length) {
    const token = all[i] as Token;
    if (token.kind === "break") {
      // The run ends at its last line break: blanks after it start the next line.
      let breaks = 0;
      let end = i;
      for (
        let j = i;
        j < all.length && (all[j]?.kind === "break" || all[j]?.kind === "blank");
        j++
      ) {
        if (all[j]?.kind === "break") {
          breaks++;
          end = j + 1;
        }
      }
      if (breaks >= BREAKS_RUN) {
        pieces.push({ kind: "breaks", count: breaks });
        i = end;
        continue;
      }
    } else if (token.kind === "blank") {
      let end = i;
      while (all[end]?.kind === "blank") end++;
      if (end - i >= BLANKS_RUN) {
        pieces.push({ kind: "blanks", count: end - i });
        i = end;
        continue;
      }
      all.slice(i, end).forEach((blank) => addText(blank.text));
      i = end;
      continue;
    } else if (token.kind === "direction") {
      pieces.push({ kind: "direction", name: DIRECTION_NAMES[token.text] ?? "" });
      i++;
      continue;
    }
    addText(token.text);
    i++;
  }
  return pieces;
}

/** Splits a title: only the direction characters become marks. */
export function titlePieces(text: string): Piece[] {
  const pieces: Piece[] = [];
  for (const token of tokens(text)) {
    if (token.kind === "direction") {
      pieces.push({ kind: "direction", name: DIRECTION_NAMES[token.text] ?? "" });
      continue;
    }
    const last = pieces.at(-1);
    if (last?.kind === "text") last.text += token.text;
    else pieces.push({ kind: "text", text: token.text });
  }
  return pieces;
}

/** The line the service adds after the changes of a file it has cut (`TRUST-7`). */
export const CHANGES_CUT_LINE = "[The rest of the changes was cut.]";

/** The details without the line about the cut, and whether it was there, at the very end only. */
export function withoutCut(details: string, line = CUT_LINE): { shown: string; cut: boolean } {
  const tail = "\n" + line;
  return details.endsWith(tail)
    ? { shown: details.slice(0, -tail.length), cut: true }
    : { shown: details, cut: false };
}

/** `Details: N lines, M characters`, or `Details shown: ... — the rest was cut` after a cut. */
export function sizeLine(texts: Texts, { lines, characters }: Size, cut: boolean): string {
  return texts.say(cut ? "details.size_cut" : "details.size", { lines, characters });
}

/** The text of a mark as the page shows it. */
export function markText(texts: Texts, piece: Exclude<Piece, { kind: "text" }>): string {
  switch (piece.kind) {
    case "breaks":
      return `⏎ ×${texts.number(piece.count)}`;
    case "blanks":
      return `␠ ×${texts.number(piece.count)}`;
    case "direction":
      return `⟨${piece.name}⟩`;
  }
}
