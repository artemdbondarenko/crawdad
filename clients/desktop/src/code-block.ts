import {
  CODE_LANGUAGES,
  guessLanguage,
  namedLanguage,
  PLAIN_TEXT,
  type CodeBlock,
  type CodeLanguage,
  type Texts,
} from "@crawdad/shared";
import { ShownCode } from "./code-lines";
import { BlockColours, HighlightQueue, type TextWork } from "./highlighter";
import { examineCode, type ExaminedCode } from "./invisible";
import { place, setText } from "./place";
import { mark } from "./widgets/marks";

/** What a block of code takes from the browser. */
export interface CodeTools {
  /** Puts a text on the clipboard; rejects when the clipboard refuses or is not there. */
  copy(text: string): Promise<void>;
  /** Whether the device has a pointer that hovers. */
  hovers(): boolean;
  later(run: () => void, ms: number): void;
  /** What the block says. */
  readonly texts: Texts;
  /** Colours the blocks of the page. */
  readonly highlights: HighlightQueue;
  /** The owner folded or unfolded a block, which has moved what is after it. */
  folded(block: HTMLElement, folded: boolean): void;
}

/** The end of the text a block is in: it may still grow, it was stopped or interrupted, or it is all here. */
export type TextEnd = "growing" | "cut" | "whole";

/** How long **Copy** says what came of a press (`UI-47`). */
const COPIED_MS = 2000;

export function browserTools(view: Window): Omit<CodeTools, "folded" | "texts"> {
  const later = (run: () => void, ms: number): void => void view.setTimeout(run, ms);
  return {
    copy: async (text) => view.navigator.clipboard.writeText(text),
    hovers: () => view.matchMedia("(any-hover: hover)").matches,
    later,
    highlights: new HighlightQueue({ now: () => view.performance.now(), later }),
  };
}

/** A block of more lines than this is long: it can be folded (`UI-48`), and its lines are numbered (`UI-51`). */
const SHORT_LINES = 25;

/** Of how many blocks this page has explained the invisible characters: each explanation needs an id. */
let explained = 0;

/**
 * A fenced block of code on the page (`UI-43`): a header with its language and **Copy**, and the code under it. It stays the same
 * while its text grows, so that nothing of its state is lost (`UI-49`).
 */
export class ShownCodeBlock {
  readonly element: HTMLElement;
  private readonly code: ShownCode;
  private readonly end: HTMLElement;
  private readonly copy: CopyButton;
  private readonly header: HTMLElement;
  /** The strip along the left edge and the button under the code: both fold and unfold a long block. */
  private readonly strip: HTMLButtonElement;
  private readonly arrow: HTMLElement;
  private readonly more: HTMLButtonElement;
  private readonly language: LanguageList;
  private readonly colours: BlockColours;
  /** The code as it is shown: without the blank lines at its end once it has ended. */
  private text = "";
  /** The guess of the language, and the code it was made for. */
  private guess: { readonly code: string; readonly language: CodeLanguage } | undefined;
  private lines = 0;
  private unfolded = false;

  constructor(
    doc: Document,
    private readonly tools: CodeTools,
    work: TextWork,
  ) {
    this.element = doc.createElement("div");
    this.element.dataset["role"] = "code-block";
    // LANG-5: the buttons are of the client, the code around them is not.
    this.element.lang = tools.texts.language;
    this.colours = new BlockColours(
      tools.highlights,
      work,
      () => this.element.isConnected,
      () => this.showCode(),
    );
    this.language = new LanguageList(doc, tools.texts, (language) => {
      this.colours.choose(language);
      this.showCode();
    });
    this.header = doc.createElement("div");
    this.header.dataset["role"] = "code-header";
    this.copy = new CopyButton(doc, tools);
    this.header.append(this.language.element, this.copy.button, this.copy.explanation);
    this.code = new ShownCode(doc, tools.texts);
    this.code.element.lang = "";
    this.end = mark(doc, "code-end", "");
    this.arrow = mark(doc, "code-fold-arrow", "");
    this.arrow.setAttribute("aria-hidden", "true");
    this.strip = this.foldButton(doc, "code-fold");
    this.strip.append(this.arrow);
    this.more = this.foldButton(doc, "code-more");
  }

  update(block: CodeBlock, textEnd: TextEnd): void {
    const ended = block.ended || textEnd !== "growing";
    const { lines, blank } = linesOf(block.text);
    // UI-47: the blank lines at the end are a mark once no more code can follow them.
    const all = ended ? lines : [...lines, ...blank];
    this.text = all.join("\n");
    this.lines = all.length;
    this.language.name(this.languageOf(block, ended));
    this.colours.want(this.text, this.language.current, !ended);
    const code = this.showCode();
    this.end.hidden = !ended || blank.length === 0;
    setContent(this.end, this.end.hidden ? "" : `⏎ ×${this.tools.texts.number(blank.length)}`);
    const incomplete = textEnd === "cut" && !block.closed && !block.ended;
    const words = this.tools.texts.say(incomplete ? "code.copy_incomplete" : "code.copy_lines", {
      lines: lines.length,
    });
    this.copy.update(code, ended ? words : undefined);
    this.showFold();
  }

  private languageOf({ language }: CodeBlock, ended: boolean): CodeLanguage {
    if (language !== undefined) return namedLanguage(language);
    // UI-44: a guess for code that still grows would change on the way.
    if (!ended) return PLAIN_TEXT;
    if (this.guess?.code !== this.text) {
      this.guess = { code: this.text, language: guessLanguage(this.text) ?? PLAIN_TEXT };
    }
    return this.guess.language;
  }

  private showCode(): ExaminedCode {
    return this.code.update(this.text, this.lines > SHORT_LINES, this.colours.pieces);
  }

  private showFold(): void {
    const long = this.lines > SHORT_LINES;
    const folded = long && !this.unfolded;
    this.element.toggleAttribute("data-folded", folded);
    this.code.fold(folded);
    const { texts } = this.tools;
    const words = folded
      ? texts.say("code.show_all", { lines: this.lines })
      : texts.say("code.show_less");
    setContent(this.more, words);
    setContent(this.arrow, folded ? "▸" : "▾");
    this.strip.setAttribute("aria-label", words);
    for (const button of [this.strip, this.more]) {
      button.setAttribute("aria-expanded", String(!folded));
    }
    place(
      this.element,
      long
        ? [this.header, this.strip, this.code.element, this.end, this.more]
        : [this.header, this.code.element, this.end],
    );
  }

  private foldButton(doc: Document, role: string): HTMLButtonElement {
    const button = doc.createElement("button");
    button.type = "button";
    button.dataset["role"] = role;
    button.addEventListener("click", () => {
      this.unfolded = !this.unfolded;
      this.showFold();
      this.tools.folded(this.element, !this.unfolded);
    });
    return button;
  }
}

/** The list of languages in the header (`UI-44`). It stays the same element, open or not, as the block changes. */
class LanguageList {
  readonly element: HTMLSelectElement;
  private readonly languages = [...CODE_LANGUAGES];
  private chosen: CodeLanguage | undefined;
  private named: CodeLanguage = PLAIN_TEXT;
  /** The entry with the word of the agent that no language has. */
  private word: HTMLOptionElement | undefined;

  constructor(
    private readonly doc: Document,
    texts: Texts,
    choose: (language: CodeLanguage) => void,
  ) {
    this.element = doc.createElement("select");
    this.element.dataset["role"] = "code-language";
    this.element.setAttribute("aria-label", texts.say("code.language"));
    this.element.append(
      ...this.languages.map((language) =>
        // The names of the languages are the same everywhere.
        this.option(language === PLAIN_TEXT ? texts.say("code.plain_text") : language.title),
      ),
    );
    this.element.addEventListener("change", () => {
      this.chosen = this.languages[this.element.selectedIndex] ?? PLAIN_TEXT;
      choose(this.chosen);
    });
  }

  /** The language the owner chose, or else the one the agent named or the code looks like. */
  get current(): CodeLanguage {
    return this.chosen ?? this.named;
  }

  /** Takes the language the block has without a choice of the owner; the word that names it may still grow. */
  name(named: CodeLanguage): void {
    if (named.title === this.named.title) return;
    this.named = named;
    this.languages.length = CODE_LANGUAGES.length;
    if (CODE_LANGUAGES.includes(named)) {
      this.word?.remove();
      this.word = undefined;
    } else {
      this.languages.push(named);
      if (!this.word) this.element.append((this.word = this.option("")));
      this.word.textContent = named.title;
    }
    this.element.selectedIndex = Math.max(0, this.languages.indexOf(this.current));
  }

  private option(title: string): HTMLOptionElement {
    const option = this.doc.createElement("option");
    option.textContent = title;
    return option;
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

/** **Copy** with the sign that the code has invisible characters, and what explains the sign (`UI-46`, `UI-47`). */
class CopyButton {
  readonly button: HTMLButtonElement;
  readonly explanation: HTMLElement;
  private readonly label: Text;
  private readonly warning: HTMLElement;
  private code: ExaminedCode = examineCode("");
  private words: string;
  private presses = 0;

  constructor(
    doc: Document,
    private readonly tools: CodeTools,
  ) {
    this.words = tools.texts.say("code.copy");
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
    this.words = words ?? this.tools.texts.say("code.copy");
    this.button.disabled = words === undefined;
    if (this.button.dataset["copied"] === undefined) setText(this.label, this.words);
    const hidden = code.invisible === 0;
    this.warning.hidden = hidden;
    this.explanation.hidden = hidden;
    setContent(this.explanation, hidden ? "" : explain(this.tools.texts, code));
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
    const { texts } = this.tools;
    const told =
      invisible > 0 && !this.tools.hovers()
        ? texts.say("code.copied_invisible", { invisible })
        : texts.say("code.copied");
    setText(this.label, done ? told : texts.say("code.not_copied"));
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

/** How many characters of the code cannot be seen, and how many of them are not copied (`UI-46`, `UI-47`). */
function explain(texts: Texts, { invisible, control }: ExaminedCode): string {
  return control === 0
    ? texts.say("code.invisible", { invisible })
    : texts.say("code.invisible_control", { invisible, control });
}
