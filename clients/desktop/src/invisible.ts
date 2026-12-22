import { DIRECTION_NAMES, SHOWN_AS_BLANK } from "./details";

/**
 * The characters of code that cannot be seen (`UI-46`): they are shown as marks, counted, and those that are
 * control characters are left out of what is copied (`UI-47`).
 */

/** A piece of shown code: text as it is, or a mark in place of a run of one invisible character. */
export type CodePiece = { kind: "text"; text: string } | { kind: "invisible"; label: string };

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

export function examineCode(code: string): ExaminedCode {
  const pieces: CodePiece[] = [];
  let invisible = 0;
  let end = 0;
  for (const { 0: run, 1: char = "", index } of code.matchAll(RUN)) {
    if (index > end) pieces.push({ kind: "text", text: code.slice(end, index) });
    const count = run.length / char.length;
    pieces.push({ kind: "invisible", label: labelOf(char, count) });
    invisible += count;
    end = index + run.length;
  }
  if (end < code.length) pieces.push({ kind: "text", text: code.slice(end) });
  const copied = code.replace(CONTROL, "");
  return { pieces, invisible, control: code.length - copied.length, copied };
}

/** `⟨RLO⟩` for a character that changes the direction of text, `⟨U+200B⟩` for any other, `⟨U+3164 ×20⟩` for a run. */
function labelOf(char: string, count: number): string {
  const code = (char.codePointAt(0) ?? 0).toString(16).toUpperCase().padStart(4, "0");
  const name = DIRECTION_NAMES[char] ?? `U+${code}`;
  return count === 1 ? `⟨${name}⟩` : `⟨${name} ×${count}⟩`;
}
