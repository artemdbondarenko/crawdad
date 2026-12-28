import { MAX_PICTURES, type MessagePicture, type Texts } from "@crawdad/shared";
import type { PictureRefusal } from "../pictures/prepare";
import type { PictureTools } from "../pictures/tools";
import { iconButton } from "./icons";
import { PictureWindow, thumbnailSize } from "./picture-view";

interface Draft {
  readonly picture: MessagePicture;
  readonly element: HTMLLIElement;
  readonly open: HTMLButtonElement;
  readonly remove: HTMLButtonElement;
}

/** The pictures of the message that is being written, above the field (`PIC-4`), and a line about them. */
export class DraftPictures {
  readonly element: HTMLElement;
  private readonly list: HTMLUListElement;
  private readonly line: HTMLElement;
  private readonly window: PictureWindow;
  private drafts: Draft[] = [];
  /** How many of the pasted pictures are not ready yet. */
  private waiting = 0;
  /** Another number once the field was emptied: what is still being prepared is not for it any more. */
  private round = 0;
  private last: Promise<void> = Promise.resolve();
  private readonly refusals = new Set<string>();
  private sending = false;

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    private readonly tools: PictureTools,
    /** Something was added or taken out, or is ready. */
    private readonly changed: () => void,
    /** Takes the focus when the last picture is taken out. */
    private readonly field: HTMLElement,
  ) {
    this.element = doc.createElement("div");
    this.element.dataset["role"] = "draft-pictures";
    this.list = doc.createElement("ul");
    this.list.setAttribute("aria-label", texts.say("composer.pictures"));
    this.line = doc.createElement("p");
    this.line.dataset["role"] = "draft-pictures-line";
    this.line.setAttribute("role", "status");
    this.window = new PictureWindow(doc, texts);
    this.element.append(this.list, this.line, this.window.element);
    this.draw();
  }

  get pictures(): readonly MessagePicture[] {
    return this.drafts.map(({ picture }) => picture);
  }

  /** Some pasted picture is still being checked or made smaller. */
  get preparing(): boolean {
    return this.waiting > 0;
  }

  /** Takes pasted files, as many as a message may hold (`PIC-1`). */
  add(files: readonly Blob[]): void {
    this.refusals.clear();
    const room = MAX_PICTURES - this.drafts.length - this.waiting;
    if (files.length > room) this.refusals.add(this.texts.say("composer.pictures_too_many"));
    for (const file of files.slice(0, Math.max(0, room))) {
      this.waiting++;
      const { round } = this;
      // One after another: a decoded picture may take hundreds of megabytes.
      this.last = this.last.then(() => this.prepare(file, round));
    }
    this.draw();
    this.changed();
  }

  /** Puts pictures that came back before the others, as their text is put before the text. */
  putBack(pictures: readonly MessagePicture[]): void {
    this.drafts.unshift(...pictures.map((picture) => this.draft(picture)));
    this.draw();
  }

  clear(): void {
    this.round++;
    this.waiting = 0;
    this.drafts = [];
    this.refusals.clear();
    this.window.close();
    this.draw();
  }

  /** While they are being sent, nothing is taken out (`PIC-6`). */
  setSending(sending: boolean): void {
    if (sending === this.sending) return;
    this.sending = sending;
    if (sending) this.refusals.clear();
    this.draw();
  }

  private async prepare(file: Blob, round: number): Promise<void> {
    if (round !== this.round) return;
    let picture: MessagePicture | PictureRefusal;
    try {
      picture = await this.tools.prepare(file);
    } catch {
      // The browser does not draw, or has no memory for a picture of this size.
      picture = "altered";
    }
    if (round !== this.round) return;
    this.waiting--;
    if (typeof picture === "string") this.refusals.add(this.texts.say(REFUSALS[picture]));
    else this.drafts.push(this.draft(picture));
    this.draw();
    this.changed();
  }

  private draft(picture: MessagePicture): Draft {
    const { doc, texts } = this;
    const element = doc.createElement("li");
    const open = doc.createElement("button");
    open.type = "button";
    open.dataset["role"] = "draft-picture";
    open.setAttribute("aria-haspopup", "dialog");
    open.addEventListener("click", () => void this.open(picture));
    const remove = doc.createElement("button");
    remove.type = "button";
    remove.dataset["role"] = "draft-picture-remove";
    const draft: Draft = { picture, element, open, remove };
    remove.addEventListener("click", () => this.remove(draft));
    element.append(open, remove);
    if (picture.reduced) {
      const note = doc.createElement("p");
      note.dataset["role"] = "draft-picture-reduced";
      // A size is not an amount, so it is written as it is (LANG-6).
      const size = { width: String(picture.width), height: String(picture.height) };
      note.textContent = texts.say("composer.picture_reduced", size);
      element.append(note);
    }
    const { width, height } = thumbnailSize(picture);
    // One that cannot be drawn stays an empty button, which can be taken out.
    this.tools.draw(picture.blob, width, height).then(
      (drawn) => open.replaceChildren(drawn),
      () => {},
    );
    return draft;
  }

  private async open(picture: MessagePicture): Promise<void> {
    const { round } = this;
    let drawn: HTMLElement;
    try {
      drawn = await this.tools.draw(picture.blob, picture.width, picture.height);
    } catch {
      return;
    }
    // Taken out or sent while it was drawn.
    if (round === this.round && this.pictures.includes(picture)) this.window.show(drawn, picture);
  }

  private remove(draft: Draft): void {
    const at = this.drafts.indexOf(draft);
    if (at < 0 || this.sending) return;
    this.drafts.splice(at, 1);
    this.refusals.clear();
    this.draw();
    const next = this.drafts[at] ?? this.drafts[at - 1];
    (next?.remove ?? this.field).focus({ preventScroll: true });
    this.changed();
  }

  private draw(): void {
    const { texts, drafts, sending } = this;
    drafts.forEach(({ open, remove }, index) => {
      const number = index + 1;
      open.setAttribute("aria-label", texts.say("composer.picture_open", { number }));
      iconButton(remove, "remove", texts.say("composer.picture_remove", { number }));
      remove.disabled = sending;
    });
    const elements = drafts.map(({ element }) => element);
    // Only what has changed is touched, so that the focus stays.
    for (const child of [...this.list.children]) {
      if (!elements.includes(child as HTMLLIElement)) child.remove();
    }
    elements.forEach((element, index) => {
      const there = this.list.children[index];
      if (there !== element) this.list.insertBefore(element, there ?? null);
    });
    this.list.hidden = drafts.length === 0;
    const words = sending
      ? [texts.say("composer.pictures_sending")]
      : [...this.refusals, ...(this.preparing ? [texts.say("composer.pictures_preparing")] : [])];
    const lines = words.map((line) => {
      const span = this.doc.createElement("span");
      span.textContent = line;
      return span;
    });
    if (words.join("\n") !== [...this.line.children].map((c) => c.textContent).join("\n")) {
      this.line.replaceChildren(...lines);
    }
    this.line.toggleAttribute("data-refused", !sending && this.refusals.size > 0);
  }
}

const REFUSALS = {
  format: "composer.pictures_format",
  unreadable: "composer.pictures_unreadable",
  too_large: "composer.pictures_too_large",
  altered: "composer.pictures_altered",
} as const satisfies Record<PictureRefusal, string>;

/**
 * The files of the clipboard when the field is to take them as pictures; `undefined` leaves the paste to the browser.
 * With a text there as well, such as from an office program, the owner means the text (`PIC-1`).
 */
export function pastedFiles(data: DataTransfer | null): File[] | undefined {
  if (!data || data.getData("text/plain") !== "") return undefined;
  const files = [...data.files];
  return files.length > 0 ? files : undefined;
}
