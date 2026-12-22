import {
  highlightCode,
  PLAIN_TEXT,
  type CodeLanguage,
  type HighlightedPiece,
} from "@crawdad/shared";

/**
 * Colours the blocks of code after they are shown (`UI-45`): one block in a task, so that the page answers the owner
 * in between, and within limits, so that no text keeps it busy.
 */

/** What the highlighter takes from the browser. */
export interface Clock {
  now(): number;
  later(run: () => void, ms: number): void;
}

/** The time spent on the blocks of one text; after this much no new one is coloured. */
export class TextWork {
  ms = 0;
}
const MAX_WORK_MS = 500;

/** A block that grows is coloured again after this long at least, and after ten times what the last time took. */
const GROWING_PAUSE_MS = 250;
const GROWING_PAUSE_TIMES = 10;

/** The colours of one block. They are of the code they were made for: what came after it has none yet. */
export class BlockColours {
  private code = "";
  private language: CodeLanguage = PLAIN_TEXT;
  private growing = false;
  /** The owner has chosen the language, which is applied whatever time was spent. */
  private chosen = false;
  private done:
    { code: string; language: CodeLanguage; pieces: readonly HighlightedPiece[] } | undefined;
  private pausedUntil = 0;

  constructor(
    private readonly queue: HighlightQueue,
    private readonly work: TextWork,
    /** Whether the block is still on the page. */
    private readonly shown: () => boolean,
    private readonly changed: () => void,
  ) {}

  /** Says what the block shows now; its colours come later. */
  want(code: string, language: CodeLanguage, growing: boolean): void {
    this.code = code;
    this.language = language;
    this.growing = growing;
    if (language.grammar) this.queue.add(this);
  }

  /** The owner chose a language, which is not held back by what was done before. */
  choose(language: CodeLanguage): void {
    this.chosen = true;
    this.pausedUntil = 0;
    this.want(this.code, language, this.growing);
  }

  /** The pieces for the beginning of the code that has its colours already. */
  get pieces(): readonly HighlightedPiece[] {
    if (!this.done || this.done.language !== this.language) return [];
    if (this.done.code === this.code) return this.done.pieces;
    return firstOf(this.done.pieces, commonStart(this.done.code, this.code));
  }

  get isWanted(): boolean {
    if (!this.language.grammar || !this.shown()) return false;
    if (this.done?.code === this.code && this.done.language === this.language) return false;
    // A block that has colours keeps them as it grows, seldom enough not to need the limit.
    return this.chosen || this.done !== undefined || this.work.ms < MAX_WORK_MS;
  }

  /** When it may be coloured. */
  get due(): number {
    return this.growing ? this.pausedUntil : 0;
  }

  get isChosen(): boolean {
    return this.chosen;
  }

  run(clock: Clock, highlight: typeof highlightCode): void {
    const start = clock.now();
    const { code, language } = this;
    this.done = { code, language, pieces: highlight(code, language) ?? [] };
    const end = clock.now();
    this.work.ms += end - start;
    this.pausedUntil = end + Math.max(GROWING_PAUSE_MS, (end - start) * GROWING_PAUSE_TIMES);
    this.changed();
  }
}

/** The blocks of the page that wait for their colours. */
export class HighlightQueue {
  private readonly waiting = new Set<BlockColours>();
  /** When the next block is coloured; undefined while none waits. */
  private next: number | undefined;
  private timers = 0;

  constructor(
    private readonly clock: Clock,
    private readonly highlight: typeof highlightCode = highlightCode,
  ) {}

  add(block: BlockColours): void {
    this.waiting.add(block);
    this.schedule();
  }

  private schedule(): void {
    let next = Infinity;
    for (const { due } of this.waiting) next = Math.min(next, due);
    if (next === Infinity || (this.next !== undefined && this.next <= next)) return;
    this.next = next;
    const timer = ++this.timers;
    this.clock.later(
      () => {
        if (timer !== this.timers) return;
        this.next = undefined;
        this.colourOne();
        this.schedule();
      },
      Math.max(0, next - this.clock.now()),
    );
  }

  private colourOne(): void {
    const now = this.clock.now();
    let first: BlockColours | undefined;
    for (const block of this.waiting) {
      // It has left the page, as when the owner went to another chat, or needs no colours any more.
      if (!block.isWanted) this.waiting.delete(block);
      else if (block.due <= now && (!first || (block.isChosen && !first.isChosen))) first = block;
    }
    if (!first) return;
    this.waiting.delete(first);
    first.run(this.clock, this.highlight);
  }
}

function commonStart(one: string, other: string): number {
  if (other.startsWith(one)) return one.length;
  let length = 0;
  while (length < one.length && one[length] === other[length]) length++;
  return length;
}

function firstOf(pieces: readonly HighlightedPiece[], length: number): HighlightedPiece[] {
  const first: HighlightedPiece[] = [];
  let rest = length;
  for (const piece of pieces) {
    if (rest <= 0) break;
    first.push(piece.text.length <= rest ? piece : { ...piece, text: piece.text.slice(0, rest) });
    rest -= piece.text.length;
  }
  return first;
}
