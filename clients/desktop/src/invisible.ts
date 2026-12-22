import type { CodeKind, HighlightedPiece } from "@crawdad/shared";
import { DIRECTION_NAMES, SHOWN_AS_BLANK } from "./details";

/**
 * The characters of code that cannot be seen (`UI-46`): they are shown as marks, counted, and those that are
 * control characters are left out of what is copied (`UI-47`).
 */

/** A piece of shown code: text, highlighted or not, or a mark in place of a run of one invisible character. */
export type CodePiece =
  { kind: "text"; text: string; token?: CodeKind } | { kind: "invisible"; label: string };

export interface ExaminedCode {
  readonly pieces: CodePiece[];
  /** How many invisible characters there are, control characters among them. */
  readonly invisible: number;
  readonly control: number;
  /** The code without its control characters. */
  readonly copied: string;
}

/** A run of the same invisible character. The space, the tab and the line break are none. */
const RUN = new RegExp(
  `((?![ \\t\\n])[\\p{Default_Ignorable_Code_Point}\\p{White_Space}\\p{Cc}${SHOWN_AS_BLANK}])\\1*`,
  "gu",
);

const CONTROL = /(?![\t\n])\p{Cc}/gu;

/**
 * `highlighted` are the pieces of the beginning of the code that has its colours, or of all of it. A mark stays a mark
 * inside them (`UI-45`, `UI-46`).
 */
export function examineCode(
  code: string,
  highlighted: readonly HighlightedPiece[] = [],
): ExaminedCode {
  const pieces: CodePiece[] = [];
  const textOf = textCutter(code, highlighted);
  let invisible = 0;
  let end = 0;
  for (const { 0: run, 1: char = "", index } of code.matchAll(RUN)) {
    pieces.push(...textOf(end, index));
    const count = run.length / char.length;
    pieces.push({ kind: "invisible", label: labelOf(char, count) });
    invisible += count;
    end = index + run.length;
  }
  pieces.push(...textOf(end, code.length));
  const copied = code.replace(CONTROL, "");
  return { pieces, invisible, control: code.length - copied.length, copied };
}

/** Gives the pieces of the text between two places of the code. Each call goes on after the one before it. */
function textCutter(
  code: string,
  highlighted: readonly HighlightedPiece[],
): (from: number, to: number) => CodePiece[] {
  let index = 0;
  /** Where the piece `index` ends in the code. */
  let pieceEnd = highlighted[0]?.text.length ?? Infinity;
  return (from, to) => {
    const pieces: CodePiece[] = [];
    while (from < to) {
      while (pieceEnd <= from) {
        index++;
        pieceEnd += highlighted[index]?.text.length ?? Infinity;
      }
      const end = Math.min(to, pieceEnd);
      const text = code.slice(from, end);
      const token = highlighted[index]?.kind;
      pieces.push(token ? { kind: "text", text, token } : { kind: "text", text });
      from = end;
    }
    return pieces;
  };
}

/** `⟨RLO⟩` for a character that changes the direction of text, `⟨U+200B⟩` for any other, `⟨U+3164 ×20⟩` for a run. */
function labelOf(char: string, count: number): string {
  const code = (char.codePointAt(0) ?? 0).toString(16).toUpperCase().padStart(4, "0");
  const name = DIRECTION_NAMES[char] ?? `U+${code}`;
  return count === 1 ? `⟨${name}⟩` : `⟨${name} ×${count}⟩`;
}
