import type { CodeBlock } from "@crawdad/shared";
import { examineCode, type CodePiece, type ExaminedCode } from "./invisible";
import { place, same, setText } from "./place";
import { mark } from "./widgets/marks";

/** What a block of code takes from the browser. */
export interface CodeTools {
  /** Puts a text on the clipboard; rejects when the clipboard refuses or is not there. */
  copy(text: string): Promise<void>;
  /** Whether the device has a pointer that hovers. */
  hovers(): boolean;
  later(run: () => void, ms: number): void;
}

/** The end of the text a block is in: it may still grow, it was stopped or interrupted, or it is all here. */
export type TextEnd = "growing" | "cut" | "whole";

/** How long **Copy** says what came of a press (`UI-47`). */
const COPIED_MS = 2000;

export function browserTools(view: Window): CodeTools {
  return {
    copy: async (text) => view.navigator.clipboard.writeText(text),
    hovers: () => view.matchMedia("(any-hover: hover)").matches,
    later: (run, ms) => view.setTimeout(run, ms),
  };
}

/** Of how many blocks this page has explained the invisible characters: each explanation needs an id. */
let explained = 0;

/**
 * A fenced block of code on the page (`UI-43`): a header with **Copy** and the code under it. It stays the same
 * while its text grows, so that nothing of its state is lost (`UI-49`).
 */
export class ShownCodeBlock {
  readonly element: HTMLElement;
  private readonly code: ShownCode;
  private readonly end: HTMLElement;
  private readonly copy: CopyButton;

  constructor(doc: Document, tools: CodeTools) {
    this.element = doc.createElement("div");
    this.element.dataset["role"] = "code-block";
    const header = doc.createElement("div");
    header.dataset["role"] = "code-header";
    this.copy = new CopyButton(doc, tools);
    header.append(this.copy.button, this.copy.explanation);
    this.code = new ShownCode(doc);
    this.end = mark(doc, "code-end", "");
    this.element.append(header, this.code.element, this.end);
  }

  update(block: CodeBlock, textEnd: TextEnd): void {
    const ended = block.ended || textEnd !== "growing";
    const { lines, blank } = linesOf(block.text);
    // UI-47: the blank lines at the end are a mark once no more code can follow them.
    const all = ended ? lines : [...lines, ...blank];
    const code = this.code.update(all.join("\n"));
    this.end.hidden = !ended || blank.length === 0;
    setContent(this.end, this.end.hidden ? "" : `⏎ ×${blank.length}`);
    const incomplete = textEnd === "cut" && !block.closed && !block.ended;
    this.copy.update(code, ended ? copyWords(lines.length, incomplete) : undefined);
  }
}

/** The lines of a block of code, with the blank ones at its end apart. */
export function linesOf(text: string): { lines: string[]; blank: string[] } {
  // The parser ends the text with a line break only when the last line is blank.
  const lines = text === "" ? [] : text.replace(/\n$/, "").split("\n");
  let end = lines.length;
  while (end > 0 && /^[ \t]*$/.test(lines[end - 1] ?? "")) end--;
  return { lines: lines.slice(0, end), blank: lines.slice(end) };
}

function copyWords(lines: number, incomplete: boolean): string {
  return `Copy ${lines} ${lines === 1 ? "line" : "lines"}${incomplete ? " of incomplete code" : ""}`;
}

/** **Copy** with the sign that the code has invisible characters, and what explains the sign (`UI-46`, `UI-47`). */
class CopyButton {
  readonly button: HTMLButtonElement;
  readonly explanation: HTMLElement;
  private readonly label: Text;
  private readonly warning: HTMLElement;
  private code: ExaminedCode = examineCode("");
  private words = "Copy";
  private presses = 0;

  constructor(
    doc: Document,
    private readonly tools: CodeTools,
  ) {
    this.button = doc.createElement("button");
    this.button.type = "button";
    this.button.dataset["role"] = "code-copy";
    this.label = doc.createTextNode(this.words);
    this.warning = mark(doc, "code-warning", "!");
    this.warning.setAttribute("aria-hidden", "true");
    this.explanation = mark(doc, "code-warning-text", "");
    this.explanation.id = `code-warning-${++explained}`;
    this.button.append(this.label, this.warning);
    this.button.addEventListener("click", () => void this.press());
  }

  /** Shows what the button would copy; without `words` the block has not ended and nothing can be copied yet. */
  update(code: ExaminedCode, words: string | undefined): void {
    this.code = code;
    this.words = words ?? "Copy";
    this.button.disabled = words === undefined;
    if (this.button.dataset["copied"] === undefined) setText(this.label, this.words);
    const hidden = code.invisible === 0;
    this.warning.hidden = hidden;
    this.explanation.hidden = hidden;
    setContent(this.explanation, hidden ? "" : explain(code));
    if (hidden) this.button.removeAttribute("aria-describedby");
    else this.button.setAttribute("aria-describedby", this.explanation.id);
  }

  private async press(): Promise<void> {
    const press = ++this.presses;
    const { copied, invisible } = this.code;
    const done = await this.tools.copy(copied).then(
      () => true,
      () => false,
    );
    if (press !== this.presses) return;
    this.button.dataset["copied"] = done ? "yes" : "no";
    // Without a pointer that hovers nobody sees the explanation before the press.
    const told =
      invisible > 0 && !this.tools.hovers() ? `Copied, ${invisible} invisible` : "Copied";
    setText(this.label, done ? told : "Not copied");
    this.tools.later(() => {
      if (press !== this.presses) return;
      delete this.button.dataset["copied"];
      setText(this.label, this.words);
    }, COPIED_MS);
  }
}

/** Changes the text of an element only when it is another one. */
function setContent(element: HTMLElement, text: string): void {
  if (element.textContent !== text) element.textContent = text;
}

function explain({ invisible, control }: ExaminedCode): string {
  const one = invisible === 1;
  const sentences = [
    `This code has ${invisible} invisible ${one ? "character" : "characters"}.`,
    one
      ? "It is shown in the code in a colour of its own."
      : "They are shown in the code in a colour of their own.",
  ];
  if (control > 0) {
    const which = one ? "It" : `${control} of them`;
    sentences.push(
      control === 1
        ? `${which} is a control character, which is not copied.`
        : `${which} are control characters, which are not copied.`,
    );
  }
  return sentences.join(" ");
}

/** The code itself: its text, with marks in place of what cannot be seen (`UI-46`). */
export class ShownCode {
  readonly element: HTMLElement;
  private readonly code: HTMLElement;
  private shown: Array<{ piece: CodePiece; node: Node }> = [];

  constructor(private readonly doc: Document) {
    this.element = doc.createElement("pre");
    this.code = doc.createElement("code");
    this.element.append(this.code);
  }

  update(text: string): ExaminedCode {
    const examined = examineCode(text);
    this.shown = examined.pieces.map((piece, index) => {
      const before = this.shown[index];
      if (before && same(before.piece, piece)) return before;
      if (before?.node instanceof Text && piece.kind === "text") {
        setText(before.node, piece.text);
        return { piece, node: before.node };
      }
      return { piece, node: this.build(piece) };
    });
    place(
      this.code,
      this.shown.map(({ node }) => node),
    );
    return examined;
  }

  private build(piece: CodePiece): Node {
    return piece.kind === "text"
      ? this.doc.createTextNode(piece.text)
      : mark(this.doc, "invisible", piece.label);
  }
}
