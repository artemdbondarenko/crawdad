import type { HighlightedPiece, Texts } from "@crawdad/shared";
import { pieceNode } from "./code-lines";
import { examineCode, type CodePiece } from "./invisible";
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

/**
 * The code of a changed file (`VIEW-4`): its lines as plain elements, with the numbers and the signs drawn by the CSS,
 * so that nobody copies them. Long code comes in parts, and so do its colours, whenever they are there.
 */
export class ChangedCode {
  readonly element: HTMLElement;
  private readonly code: HTMLElement;
  private lines: readonly NumberedLine[] = [];
  private colours: LineColours = {};
  /** The lines that are on the page as a whole. */
  private shown = new Map<number, HTMLElement>();
  private work: Work[] = [];
  private isPlanned = false;

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    /** Runs something once the page has answered the owner. */
    private readonly later: (run: () => void) => void = (run) => void setTimeout(run, 0),
  ) {
    this.element = doc.createElement("pre");
    this.element.dataset["role"] = "change-code";
    this.code = doc.createElement("code");
    this.element.append(this.code);
  }

  /** Shows the lines of another file, or of another content of it; the first part at once. */
  show(lines: readonly ChangedLine[]): void {
    let now = 0;
    let before = 0;
    this.lines = lines.map(({ change, text }) => {
      if (change !== "added") before++;
      if (change !== "removed") now++;
      return { change, text, number: change === "removed" ? before : now };
    });
    this.colours = {};
    this.shown = new Map();
    this.code.replaceChildren();
    this.work = stretches(lines).map((stretch) => {
      const part = this.doc.createElement("span");
      part.dataset["role"] = "change-part";
      this.code.append(part);
      return stretch.folded ? this.fold(part, stretch) : this.put(part, stretch);
    });
    this.go();
  }

  /** Gives the lines that `show` got their colours. */
  colour(colours: LineColours): void {
    this.colours = colours;
    // A line that comes later has them from the start.
    const lines = [...this.shown];
    let next = 0;
    this.work.push((room) => {
      while (room.left > 0) {
        const [index, element] = lines[next++] ?? [];
        if (index === undefined || !element) return true;
        const pieces = this.pieces(index);
        room.left -= LINE;
        // A line of so many pieces came in parts, and is not worth doing again.
        if (pieces.length > PART || !pieces.some((piece) => "token" in piece)) continue;
        room.left -= pieces.length;
        element.replaceChildren(...this.said(index), ...this.nodes(pieces), "\n");
      }
      return false;
    });
    this.go();
  }

  /** Does one part now and the others later. */
  private go(): void {
    const room = { left: PART };
    while (room.left > 0 && this.work[0]?.(room)) this.work.shift();
    this.plan();
  }

  private plan(): void {
    if (this.isPlanned || this.work.length === 0) return;
    this.isPlanned = true;
    this.later(() => {
      this.isPlanned = false;
      this.go();
    });
  }

  private fold(part: HTMLElement, stretch: Stretch): Work {
    return (room) => {
      const more = this.doc.createElement("button");
      more.type = "button";
      more.dataset["role"] = "change-more";
      more.textContent = this.texts.say("change.show_same", { lines: stretch.to - stretch.from });
      more.addEventListener("click", () => {
        more.remove();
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
    const line = this.lines[index];
    if (!line) return [];
    const { now, before } = this.colours;
    const colours = (line.change === "removed" ? before : now)?.[line.number - 1];
    return examineCode(line.text, colours).pieces;
  }

  private nodes(pieces: readonly CodePiece[]): Node[] {
    return pieces.map((piece) => pieceNode(this.doc, this.texts, piece));
  }

  /** The words for a screen reader, where the lines become added, removed or unchanged ones. */
  private said(index: number): Node[] {
    const change = this.lines[index]?.change;
    const before = this.lines[index - 1]?.change ?? "same";
    if (!change || change === before) return [];
    return [mark(this.doc, "change-says", this.texts.say(`change.${change}`))];
  }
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
