import type { HighlightedPiece, Texts } from "@crawdad/shared";
import { pieceNode } from "./code-lines";
import { examineCode, type CodePiece } from "./invisible";
import { sameLines } from "./line-map";
import { mark } from "./widgets/marks";

/** A line of a changed file; the old and the new ones are in one text (`VIEW-4`). */
export interface ChangedLine {
  readonly change: "same" | "added" | "removed";
  readonly text: string;
}

/** The colours of the lines, by the number of the line from 0 in the new content and in the old one. */
export interface LineColours {
  readonly now?: ReadonlyArray<readonly HighlightedPiece[]> | undefined;
  readonly before?: ReadonlyArray<readonly HighlightedPiece[]> | undefined;
}

/** More unchanged lines in a row than this are folded, but for those next to a change. */
const LONGEST_SAME = 10;
const NEXT_TO_CHANGE = 3;

/** How many nodes come to the page at a time, so that the owner's input has its turn in between. */
const PART = 3_000;
/** What a line takes of it besides its pieces. */
const LINE = 4;

interface NumberedLine extends ChangedLine {
  /** From 1, in the new content, or in the old one for a removed line. */
  readonly number: number;
}

/** How many nodes the part under way may still bring. */
interface Room {
  left: number;
}

/** What waits for its turn: it does as much as there is room for and says whether it is done. */
type Work = (room: Room) => boolean;

/** Lines in a row that are shown or folded together. */
interface Stretch {
  readonly from: number;
  readonly to: number;
  readonly folded: boolean;
}

type LinePieces = readonly HighlightedPiece[] | undefined;

/** What a view takes over from the one before it, by the number of the line in the new one. */
interface Kept {
  readonly unfolded: ReadonlySet<number>;
  readonly colours: readonly LinePieces[];
}

/**
 * The code of a changed file (`VIEW-4`): its lines as plain elements, with the numbers and the signs drawn by the CSS,
 * so that nobody copies them. Long code comes in parts, and so do its colours, whenever they are there.
 */
export class ChangedCode {
  readonly element: HTMLElement;
  private view: CodeView | undefined;
  /** Another content of the same file; it takes the place of `view` once it is whole. */
  private next: CodeView | undefined;
  private isPlanned = false;

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    /** Runs something once the page has answered the owner. */
    private readonly later: (run: () => void) => void = (run) => void setTimeout(run, 0),
  ) {
    this.element = doc.createElement("pre");
    this.element.dataset["role"] = "change-code";
    this.element.lang = ""; // LANG-5
    // It scrolls, also from the keyboard.
    this.element.tabIndex = 0;
  }

  /** Shows the lines of another file from their beginning; the first part at once. */
  show(lines: readonly ChangedLine[]): void {
    this.view = this.viewOf(lines);
    this.next = undefined;
    this.element.replaceChildren(this.view.element);
    this.element.scrollTop = 0;
    this.go();
  }

  /**
   * Shows another content of the same file: the parts the owner unfolded stay, and so does the place of reading
   * (`VIEW-7`). Returns false when it is the content that is shown.
   */
  update(lines: readonly ChangedLine[]): boolean {
    const { view } = this;
    if (!view) {
      this.show(lines);
      return true;
    }
    if (isSameContent((this.next ?? view).lines, lines)) return false;
    const text = (line: ChangedLine): string => line.text;
    const places = sameLines(view.lines.map(text), lines.map(text));
    const unfolded = new Set<number>();
    const colours: LinePieces[] = [];
    for (const [line, place] of places.entries()) {
      if (place === undefined) continue;
      if (view.unfolded.has(line)) unfolded.add(place);
      colours[place] = view.colours[line];
    }
    const next = this.viewOf(lines, { unfolded, colours });
    next.work.push(() => {
      this.replace(view, next, places);
      return true;
    });
    this.next = next;
    this.go();
    return true;
  }

  /** Gives the lines that came last their colours. */
  colour(colours: LineColours): void {
    (this.next ?? this.view)?.colour(colours);
    this.go();
  }

  private viewOf(lines: readonly ChangedLine[], kept?: Kept): CodeView {
    return new CodeView(this.doc, this.texts, lines, () => this.go(), kept);
  }

  /** Puts `next` in the place of `view` so that the first line in sight stays where it is on the screen. */
  private replace(view: CodeView, next: CodeView, places: readonly (number | undefined)[]): void {
    const { element } = this;
    const { scrollTop } = element;
    const top = element.getBoundingClientRect().top;
    const before = view.linesInOrder();
    const first = before.findIndex(([, line]) => line.getBoundingClientRect().bottom > top);
    let kept: { line: HTMLElement; top: number } | undefined;
    // The nearest line that is still there, the one below before the one above.
    for (let away = 0; first >= 0 && !kept && away < before.length; away++) {
      for (const at of [first + away, first - away]) {
        const [index, old] = before[at] ?? [];
        const place = index === undefined ? undefined : places[index];
        const line = place === undefined ? undefined : next.shown.get(place);
        if (!old || !line) continue;
        kept = { line, top: old.getBoundingClientRect().top };
        break;
      }
    }

    const hadFocus = view.element.contains(this.doc.activeElement);
    this.view = next;
    this.next = undefined;
    element.replaceChildren(next.element);
    element.scrollTop = scrollTop;
    if (kept) element.scrollTop += kept.line.getBoundingClientRect().top - kept.top;
    if (hadFocus) element.focus({ preventScroll: true });
  }

  /** Does one part now and the others later. */
  private go(): void {
    const room = { left: PART };
    // The one on the page first: the owner may have unfolded something in it.
    for (const view of [this.view, this.next]) {
      while (room.left > 0 && view?.work[0]?.(room)) view.work.shift();
    }
    this.plan();
  }

  private plan(): void {
    if (this.isPlanned || !(this.view?.work.length || this.next?.work.length)) return;
    this.isPlanned = true;
    this.later(() => {
      this.isPlanned = false;
      this.go();
    });
  }
}

/** One content of a file; what is left of drawing it is in `work`. */
class CodeView {
  readonly element: HTMLElement;
  readonly lines: readonly NumberedLine[];
  /** The lines that are drawn as a whole. */
  readonly shown = new Map<number, HTMLElement>();
  /** The lines of the parts that the owner unfolded. */
  readonly unfolded: Set<number>;
  readonly work: Work[];
  colours: readonly LinePieces[];

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    lines: readonly ChangedLine[],
    private readonly go: () => void,
    kept: Kept = { unfolded: new Set(), colours: [] },
  ) {
    let now = 0;
    let before = 0;
    this.lines = lines.map(({ change, text }) => {
      if (change !== "added") before++;
      if (change !== "removed") now++;
      return { change, text, number: change === "removed" ? before : now };
    });
    this.colours = kept.colours;
    this.unfolded = new Set(kept.unfolded);
    this.element = doc.createElement("code");
    this.work = stretches(lines).map((stretch) => {
      const part = this.doc.createElement("span");
      part.dataset["role"] = "change-part";
      this.element.append(part);
      if (!stretch.folded) return this.put(part, stretch);
      if (!this.isUnfolded(stretch)) return this.fold(part, stretch);
      this.unfold(stretch);
      return this.put(part, stretch);
    });
  }

  /** The lines that are drawn, from the top. */
  linesInOrder(): readonly (readonly [number, HTMLElement])[] {
    return [...this.shown].sort(([a], [b]) => a - b);
  }

  /** A line that comes later has its colours from the start. */
  colour({ now, before }: LineColours): void {
    const old = this.colours;
    this.colours = this.lines.map(
      ({ change, number }) => (change === "removed" ? before : now)?.[number - 1],
    );
    const lines = [...this.shown];
    let next = 0;
    this.work.push((room) => {
      while (room.left > 0) {
        const [index, element] = lines[next++] ?? [];
        if (index === undefined || !element) return true;
        room.left -= LINE;
        if (isSameColour(old[index], this.colours[index])) continue;
        const pieces = this.pieces(index);
        // A line of so many pieces came in parts, and is not worth doing again.
        if (pieces.length > PART) continue;
        room.left -= pieces.length;
        element.replaceChildren(...this.said(index), ...this.nodes(pieces), "\n");
      }
      return false;
    });
  }

  private isUnfolded({ from, to }: Stretch): boolean {
    for (let line = from; line < to; line++) if (this.unfolded.has(line)) return true;
    return false;
  }

  private unfold({ from, to }: Stretch): void {
    for (let line = from; line < to; line++) this.unfolded.add(line);
  }

  private fold(part: HTMLElement, stretch: Stretch): Work {
    return (room) => {
      const more = this.doc.createElement("button");
      more.type = "button";
      more.lang = this.texts.language;
      more.dataset["role"] = "change-more";
      more.textContent = this.texts.say("change.show_same", { lines: stretch.to - stretch.from });
      more.addEventListener("click", () => {
        more.remove();
        this.unfold(stretch);
        // The first lines come with the press, before anything that waits.
        this.work.unshift(this.put(part, stretch));
        this.go();
        const first = part.firstElementChild;
        if (first instanceof HTMLElement) {
          first.tabIndex = -1;
          first.focus({ preventScroll: true });
        }
      });
      part.append(more);
      room.left -= LINE;
      return true;
    };
  }

  /** Puts the lines of `stretch` into `part`, from where it stopped the last time. */
  private put(part: HTMLElement, { from, to }: Stretch): Work {
    let next = from;
    /** The line that is not whole yet, and how many of its pieces it has. */
    let half: { element: HTMLElement; pieces: readonly CodePiece[]; done: number } | undefined;
    return (room) => {
      while (room.left > 0) {
        if (!half) {
          const line = this.lines[next];
          if (next >= to || !line) return true;
          const element = mark(this.doc, "change-line", "");
          element.dataset["change"] = line.change;
          element.dataset["line"] = String(line.number);
          element.append(...this.said(next));
          part.append(element);
          half = { element, pieces: this.pieces(next), done: 0 };
          room.left -= LINE;
        }
        const pieces = half.pieces.slice(half.done, half.done + Math.max(1, room.left));
        half.element.append(...this.nodes(pieces));
        half.done += pieces.length;
        room.left -= pieces.length;
        if (half.done < half.pieces.length) return false;
        half.element.append("\n");
        this.shown.set(next, half.element);
        half = undefined;
        next++;
      }
      return next >= to;
    };
  }

  private pieces(index: number): readonly CodePiece[] {
    return examineCode(this.lines[index]?.text ?? "", this.colours[index]).pieces;
  }

  private nodes(pieces: readonly CodePiece[]): Node[] {
    return pieces.map((piece) => pieceNode(this.doc, this.texts, piece));
  }

  /** The words for a screen reader, where the lines become added, removed or unchanged ones. */
  private said(index: number): Node[] {
    const change = this.lines[index]?.change;
    const before = this.lines[index - 1]?.change ?? "same";
    if (!change || change === before) return [];
    const words = mark(this.doc, "change-says", this.texts.say(`change.${change}`));
    words.lang = this.texts.language;
    return [words];
  }
}

function isSameContent(one: readonly ChangedLine[], other: readonly ChangedLine[]): boolean {
  return (
    one.length === other.length &&
    one.every(({ change, text }, at) => change === other[at]?.change && text === other[at].text)
  );
}

function isSameColour(one: LinePieces = [], other: LinePieces = []): boolean {
  const kinds = (pieces: readonly HighlightedPiece[]): string =>
    pieces.some(({ kind }) => kind) ? JSON.stringify(pieces) : "";
  return kinds(one) === kinds(other);
}

/** The lines in the stretches that are shown and folded, in their order. */
function stretches(lines: readonly ChangedLine[]): Stretch[] {
  const found: Stretch[] = [];
  const add = (from: number, to: number, folded: boolean): void => {
    if (from === to) return;
    const last = found.at(-1);
    if (last && !last.folded && !folded) found[found.length - 1] = { ...last, to };
    else found.push({ from, to, folded });
  };
  for (let from = 0, to = 0; from < lines.length; from = to) {
    const isSame = lines[from]?.change === "same";
    while (to < lines.length && (lines[to]?.change === "same") === isSame) to++;
    if (!isSame || to - from <= LONGEST_SAME) {
      add(from, to, false);
      continue;
    }
    const head = from === 0 ? from : from + NEXT_TO_CHANGE;
    const tail = to === lines.length ? to : to - NEXT_TO_CHANGE;
    add(from, head, false);
    add(head, tail, true);
    add(tail, to, false);
  }
  return found;
}
