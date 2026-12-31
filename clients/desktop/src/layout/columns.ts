import type { Texts } from "@crawdad/shared";
import { iconButton, pictureOf } from "../widgets/icons";
import type { ColumnId } from "./format";

const TITLES = {
  chats: "column.chats",
  chat: "column.chat",
  changes: "column.changes",
  file: "column.file",
} as const;

/** What the strip of a column says when something in it waits for the owner (`LAYOUT-10`). */
const WAITING: Partial<Record<ColumnId, "column.chats.waiting" | "column.chat.waiting">> = {
  chats: "column.chats.waiting",
  chat: "column.chat.waiting",
};

/** What the columns of the files and of the code say of the changes (`VIEW-1`, `VIEW-6`). */
export interface ColumnChanges {
  /** The number of changed files; undefined while none is shown. */
  readonly count: number | undefined;
  /** Rules of git or the repository changed a short while ago. */
  readonly recent: boolean;
  /** Until a file is chosen there is no code to unfold. */
  readonly hasFile: boolean;
}

/** The columns that fold to the left; the others fold to the right. */
const TO_THE_LEFT: ReadonlySet<ColumnId> = new Set<ColumnId>(["chats", "chat"]);

interface Column {
  readonly id: ColumnId;
  readonly slot: HTMLElement;
  readonly head: HTMLElement;
  readonly fold: HTMLButtonElement;
  readonly body: HTMLElement;
  readonly strip: HTMLButtonElement;
  /** What the strip says, and the sign before it. */
  readonly words: HTMLElement;
  readonly sign: HTMLElement;
  /** The number of changed files, at the title and on the strip. */
  readonly counts: readonly HTMLElement[];
  folded: boolean;
  /** How far everything in the column was scrolled when it was hidden: a browser may forget that. */
  scrolled: ReadonlyMap<Element, number>;
}

/**
 * The columns of the variant that is shown (`LAYOUT-7`–`LAYOUT-9`): a title with a button above each, or a strip in
 * place of a folded one. What the owner folded and unfolded is kept while the page lives, whatever the variant.
 */
export class Columns {
  /** Whether the owner folded a column or unfolded it, the latest choice last. */
  private readonly choices = new Map<ColumnId, "folded" | "unfolded">();
  private columns: Column[] = [];
  private oneOf: readonly ColumnId[] = [];
  private waiting: ReadonlySet<ColumnId> = new Set();
  private changes: ColumnChanges = { count: undefined, recent: false, hasFile: false };

  /** `changed` is called after the owner folded or unfolded a column. */
  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    private readonly changed: () => void,
  ) {}

  /** Forgets the columns of the variant before; `oneOf` are those of which one is unfolded at a time. */
  start(oneOf: readonly ColumnId[] = []): void {
    this.columns = [];
    this.oneOf = oneOf;
  }

  /** Makes `slot` a column and returns the element for its content. */
  add(slot: HTMLElement, id: ColumnId, foldedAtFirst: boolean): HTMLElement {
    const title = this.texts.say(TITLES[id]);
    const left = TO_THE_LEFT.has(id);
    const head = this.part("div", "column-head");
    const name = this.part("span", "column-title");
    const fold = this.part("button", "column-fold");
    const body = this.part("div", "column-body");
    const strip = this.part("button", "column-strip");

    name.textContent = title;
    fold.type = "button";
    fold.ariaExpanded = "true";
    iconButton(
      fold,
      left ? "foldLeft" : "foldRight",
      this.texts.say("column.fold", { column: title }),
    );
    strip.type = "button";
    strip.ariaExpanded = "false";
    const sign = this.part("span", "column-sign");
    sign.ariaHidden = "true";
    const words = this.part("span", "column-words");
    const counts = [this.part("span", "column-count"), this.part("span", "column-count")] as const;
    strip.append(pictureOf(this.doc, left ? "foldRight" : "foldLeft"), sign, counts[1], words);
    head.append(name, counts[0], fold);
    slot.dataset["column"] = id;
    slot.append(head, body, strip);

    const choice = this.choices.get(id);
    const folded = choice ? choice === "folded" : foldedAtFirst;
    const column = {
      ...{ id, slot, head, fold, body, strip, words, sign, counts },
      folded,
      scrolled: new Map(),
    };
    this.columns.push(column);
    this.drawStrip(column);
    fold.addEventListener("click", () => this.fold(column));
    strip.addEventListener("click", () => this.unfold(column));
    return body;
  }

  /** Shows the columns as they are folded; without `foldable`, as on the pairing screen, all of them whole. */
  show(foldable: boolean): void {
    this.settle();
    this.draw(foldable);
  }

  /** Marks the strips of the columns in which something waits for the owner (`LAYOUT-10`). */
  wait(waiting: ReadonlySet<ColumnId>): void {
    this.waiting = waiting;
    for (const column of this.columns) this.drawStrip(column);
  }

  /** Shows what there is to say of the changes. */
  tell(changes: ColumnChanges): void {
    this.changes = changes;
    for (const column of this.columns) this.drawStrip(column);
  }

  /**
   * Unfolds a column because of what the owner did in another one, also in a variant that comes later. The focus stays
   * where it is, unless that column has folded for this one (`LAYOUT-8`).
   */
  open(id: ColumnId): void {
    const column = this.columns.find((one) => one.id === id);
    if (column) column.folded = false;
    const focused = this.doc.activeElement;
    this.choose(id, "unfolded");
    if (column && focused?.closest("[hidden]")) column.fold.focus({ preventScroll: true });
  }

  private drawStrip({ id, words, sign, counts, strip }: Column): void {
    const { count, recent, hasFile } = this.changes;
    const waiting = this.waiting.has(id) ? WAITING[id] : undefined;
    const hasSign = waiting !== undefined || (id === "changes" && recent);
    sign.hidden = !hasSign;
    sign.textContent = hasSign ? "!" : "";
    const said = this.texts.say(waiting ?? TITLES[id]);
    if (words.textContent !== said) words.textContent = said;

    for (const badge of counts) {
      badge.hidden = id !== "changes" || count === undefined;
      badge.textContent = badge.hidden ? "" : this.texts.number(count ?? 0);
      badge.role = "img";
      badge.ariaLabel = badge.hidden
        ? null
        : this.texts.say("changes.count", { count: count ?? 0 });
    }
    if (id === "changes") {
      const more = this.saidOfChanges();
      strip.ariaLabel = more ?? null;
      strip.title = more ?? "";
    }
    strip.ariaDisabled = String(id === "file" && !hasFile);
  }

  private saidOfChanges(): string | undefined {
    const { count, recent } = this.changes;
    if (count === undefined) return recent ? this.texts.say("column.changes.recent") : undefined;
    return this.texts.say(recent ? "column.changes.count_recent" : "column.changes.count", {
      count,
    });
  }

  private fold(column: Column): void {
    if (this.isLast(column)) return;
    column.folded = true;
    this.choose(column.id, "folded");
    column.strip.focus({ preventScroll: true });
  }

  private unfold(column: Column): void {
    if (column.strip.ariaDisabled === "true") return;
    column.folded = false;
    this.choose(column.id, "unfolded");
    column.fold.focus({ preventScroll: true });
  }

  private choose(id: ColumnId, choice: "folded" | "unfolded"): void {
    // Set anew, it becomes the latest one.
    this.choices.delete(id);
    this.choices.set(id, choice);
    this.show(true);
    this.changed();
  }

  /** `LAYOUT-8`: one of `oneOf` at most, the one the owner unfolded last, and at least one of all. */
  private settle(): void {
    const latest = [...this.choices]
      .filter(([, choice]) => choice === "unfolded")
      .map(([id]) => id);
    const rivals = this.columns.filter(({ id, folded }) => !folded && this.oneOf.includes(id));
    // Nothing the owner unfolded is among them: the first one in the order of the page.
    const kept = rivals.reduce<Column | undefined>(
      (best, rival) => (best && latest.indexOf(best.id) >= latest.indexOf(rival.id) ? best : rival),
      undefined,
    );
    for (const rival of rivals) rival.folded = rival !== kept;

    const [first] = this.columns;
    if (first && this.columns.every(({ folded }) => folded)) first.folded = false;
  }

  private draw(foldable: boolean): void {
    for (const column of this.columns) {
      const hide = foldable && column.folded;
      const was = column.body.hidden;
      if (hide && !was) column.scrolled = scrolledIn(column.slot);
      column.head.hidden = !foldable || hide;
      column.body.hidden = hide;
      column.strip.hidden = !hide;
      column.slot.toggleAttribute("data-folded", hide);
      column.fold.ariaDisabled = String(this.isLast(column));
      if (was && !hide) {
        for (const [element, top] of column.scrolled) element.scrollTop = top;
      }
    }
  }

  private isLast(column: Column): boolean {
    return this.columns.every((other) => other === column || other.folded);
  }

  private part<Tag extends "div" | "span" | "button">(
    tag: Tag,
    role: string,
  ): HTMLElementTagNameMap[Tag] {
    const element = this.doc.createElement(tag);
    element.dataset["role"] = role;
    return element;
  }
}

function scrolledIn(slot: HTMLElement): ReadonlyMap<Element, number> {
  const scrolled = [slot, ...slot.querySelectorAll("*")].filter(({ scrollTop }) => scrollTop > 0);
  return new Map(scrolled.map((element) => [element, element.scrollTop]));
}
