/** A part of the text in the field, from one position to another. */
interface Range {
  readonly start: number;
  readonly end: number;
}

/** Text ends so when what follows needs no space: with a space or an opening bracket or quote. */
const OPEN_END = /(^|[\s\p{Ps}\p{Pi}])$/u;
/** Text begins so when it needs no space before it: with a space, or a sign that belongs to the word before. */
const CLOSED_START = /^($|[\s\p{Pe}\p{Pf}.,;:!?…])/u;

/**
 * Puts dictated text into the message field and marks it until the owner changes the text (`VOICE-10`, `VOICE-12`).
 * A field cannot colour a part of its text, so `layer` lies under it with the same text, invisible but for the
 * background of what was dictated. Put it into the same place as the field.
 */
export class DictatedText {
  readonly layer: HTMLDivElement;
  private ranges: readonly Range[] = [];

  /**
   * @param field the message field
   * @param changed called when the marks appear or go away
   */
  constructor(
    private readonly field: HTMLTextAreaElement,
    private readonly changed: () => void = () => {},
  ) {
    this.layer = field.ownerDocument.createElement("div");
    this.layer.dataset["role"] = "dictated";
    this.layer.setAttribute("aria-hidden", "true");
    this.layer.hidden = true;
    field.addEventListener("input", () => this.clear());
    field.addEventListener("scroll", () => this.follow());
  }

  /** Whether there is dictated text the owner has neither changed nor sent. */
  get marked(): boolean {
    return this.ranges.length > 0;
  }

  /** Puts `text` at the cursor or after the selection; works while the field is disabled too. */
  insert(text: string): void {
    const { field } = this;
    const at = field.selectionEnd;
    const before = field.value.slice(0, at);
    const after = field.value.slice(at);
    const lead = OPEN_END.test(before) ? "" : " ";
    const trail = CLOSED_START.test(after) ? "" : " ";
    const start = at + lead.length;
    const end = start + text.length;
    const shift = lead.length + text.length + trail.length;
    const moved = this.ranges.flatMap((range) => {
      if (range.end <= at) return [range];
      const rest = { start: Math.max(range.start, at) + shift, end: range.end + shift };
      return range.start < at ? [{ start: range.start, end: at }, rest] : [rest];
    });
    this.ranges = [...moved, { start, end }].sort((one, other) => one.start - other.start);
    field.value = before + lead + text + trail + after;
    field.setSelectionRange(end, end);
    const mark = this.draw(start);
    // The beginning is what the owner reads first, though the cursor is at the end.
    if (mark) field.scrollTop = mark.offsetTop - mark.offsetHeight / 2;
    this.follow();
    this.changed();
  }

  /** Puts `text` on lines of its own above everything; what was dictated stays marked. */
  prepend(text: string): void {
    const { field } = this;
    const added = field.value === "" ? text : `${text}\n`;
    this.ranges = this.ranges.map(({ start, end }) => ({
      start: start + added.length,
      end: end + added.length,
    }));
    field.value = added + field.value;
    this.draw();
    this.follow();
  }

  /** The owner changed the text or sent it, or it is gone: nothing is marked any more. */
  clear(): void {
    if (!this.marked) return;
    this.ranges = [];
    this.draw();
    this.changed();
  }

  /** Draws the layer; gives the mark that begins at `position`. */
  private draw(position?: number): HTMLElement | undefined {
    const { layer, field } = this;
    layer.hidden = !this.marked;
    if (!this.marked) {
      layer.replaceChildren();
      return undefined;
    }
    let found: HTMLElement | undefined;
    let at = 0;
    const nodes: Array<Node | string> = [];
    for (const { start, end } of this.ranges) {
      const mark = field.ownerDocument.createElement("mark");
      mark.textContent = field.value.slice(start, end);
      nodes.push(field.value.slice(at, start), mark);
      at = end;
      if (start === position) found = mark;
    }
    // A character without a width: without it an empty last line would have no height here.
    nodes.push(`${field.value.slice(at)}\u200b`);
    layer.replaceChildren(...nodes);
    return found;
  }

  private follow(): void {
    this.layer.scrollTop = this.field.scrollTop;
  }
}
