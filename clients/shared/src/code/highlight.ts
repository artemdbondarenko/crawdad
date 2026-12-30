import type { Emitter } from "highlight.js";
import core from "highlight.js/lib/core";
import { CODE_LANGUAGES, type CodeLanguage } from "./languages";

/** What a piece of code is, in the client's own words (`STYLE-8`). */
export type CodeKind =
  "comment" | "keyword" | "string" | "number" | "name" | "property" | "meta" | "added" | "removed";

export interface HighlightedPiece {
  readonly text: string;
  readonly kind?: CodeKind;
}

/** Longer code, or code with a longer line, is not highlighted (`UI-45`). */
export const MAX_CHARS = 20_000;
const MAX_LINE_CHARS = 1_000;

/** The kinds by the first part of the name that `highlight.js` gives a piece, as `title` of `title.function`. */
const KINDS: ReadonlyMap<string, CodeKind> = new Map([
  ["comment", "comment"],
  ["quote", "comment"],
  ["keyword", "keyword"],
  ["string", "string"],
  ["regexp", "string"],
  ["char", "string"],
  ["number", "number"],
  ["literal", "number"],
  ["title", "name"],
  ["class", "name"],
  ["type", "name"],
  ["built_in", "name"],
  ["attr", "property"],
  ["attribute", "property"],
  ["property", "property"],
  ["meta", "meta"],
  ["addition", "added"],
  ["deletion", "removed"],
]);

/** Collects the pieces in place of the HTML that the library would build (ADR-0018). */
class Pieces implements Emitter {
  readonly pieces: HighlightedPiece[] = [];
  private readonly scopes: Array<CodeKind | undefined> = [];

  /** The library calls this and `closeNode` too, though its types do not name them. */
  openNode(name: string): void {
    const scope = name.split(".")[0] ?? "";
    // Code inside a string, as in `${…}`, is code again. Any other piece the client has no kind for, such as a
    // tag in a comment, is a part of what it is in.
    this.scopes.push(scope === "subst" ? undefined : (KINDS.get(scope) ?? this.scopes.at(-1)));
  }

  closeNode(): void {
    this.scopes.pop();
  }

  startScope(name: string): void {
    this.openNode(name);
  }

  endScope(): void {
    this.closeNode();
  }

  addText(text: string): void {
    this.add(text, this.scopes.at(-1));
  }

  __addSublanguage(emitter: Emitter): void {
    if (emitter instanceof Pieces) {
      for (const { text, kind } of emitter.pieces) this.add(text, kind);
    }
  }

  finalize(): void {}

  toHTML(): string {
    return "";
  }

  private add(text: string, kind: CodeKind | undefined): void {
    const last = this.pieces.at(-1);
    if (last && last.kind === kind)
      this.pieces[this.pieces.length - 1] = piece(last.text + text, kind);
    else if (text !== "") this.pieces.push(piece(text, kind));
  }
}

function piece(text: string, kind: CodeKind | undefined): HighlightedPiece {
  return kind === undefined ? { text } : { text, kind };
}

/** An instance of the client's own: the settings and the languages of the shared one belong to everybody. */
const highlighter = core.newInstance();
highlighter.configure({ __emitter: Pieces });
for (const { names, grammar } of CODE_LANGUAGES) {
  if (grammar) highlighter.registerLanguage(names[0], grammar);
}

/**
 * The pieces of `code` by the rules of `language`; joined, they are the code. Undefined when the code stays plain
 * (`UI-45`): the language has no rules, the code is over the limits or the library failed.
 */
export function highlightCode(
  code: string,
  language: CodeLanguage,
): readonly HighlightedPiece[] | undefined {
  if (code.length > MAX_CHARS) return undefined;
  if (code.split("\n").some((line) => line.length > MAX_LINE_CHARS)) return undefined;
  return highlightWholeCode(code, language);
}

/** The same without the limits, for whoever can end it when it takes too long (`VIEW-4`). */
export function highlightWholeCode(
  code: string,
  { names, grammar }: CodeLanguage,
): readonly HighlightedPiece[] | undefined {
  if (!grammar) return undefined;
  try {
    const { _emitter: emitter } = highlighter.highlight(code, {
      language: names[0],
      ignoreIllegals: true,
    });
    const pieces = emitter instanceof Pieces ? emitter.pieces : [];
    // After an error inside it the library returns what it had by then.
    return pieces.map(({ text }) => text).join("") === code ? pieces : undefined;
  } catch {
    return undefined;
  }
}
