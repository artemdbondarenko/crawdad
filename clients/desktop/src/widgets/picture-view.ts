import type { PictureProblem, ShownPicture, Texts } from "@crawdad/shared";
import { mark } from "./marks";

/** The largest size of a picture in an entry, in CSS pixels. */
const WIDTH = 320;
const HEIGHT = 240;

interface Size {
  readonly width: number;
  readonly height: number;
}

/** The size of a picture in an entry, with its proportions; no side is ever nothing. */
export function thumbnailSize({ width, height }: Size): Size {
  const scale = Math.min(1, WIDTH / width, HEIGHT / height);
  return {
    width: Math.max(1, Math.round(width * scale)),
    height: Math.max(1, Math.round(height * scale)),
  };
}

/** The window with one picture (`PIC-7`): all of it, or in its actual size when the window is smaller. */
export class PictureWindow {
  readonly element: HTMLDialogElement;
  private readonly room: HTMLElement;
  private readonly actual: HTMLButtonElement;

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
  ) {
    this.element = doc.createElement("dialog");
    this.element.dataset["role"] = "full-picture";
    this.element.setAttribute("aria-label", texts.say("picture"));
    this.room = doc.createElement("div");
    // In its actual size the picture is scrolled with the keyboard too.
    this.room.tabIndex = 0;
    this.actual = doc.createElement("button");
    this.actual.type = "button";
    this.actual.dataset["role"] = "picture-actual-size";
    this.actual.addEventListener("click", () =>
      this.showActual(!this.element.hasAttribute("data-actual")),
    );
    const close = doc.createElement("button");
    close.type = "button";
    close.autofocus = true;
    close.textContent = texts.say("conversation.close");
    close.addEventListener("click", () => this.element.close());
    const buttons = doc.createElement("div");
    buttons.dataset["role"] = "picture-buttons";
    buttons.append(this.actual, close);
    this.element.append(buttons, this.room);
    // Esc closes it too, and the browser gives the focus back.
    this.element.addEventListener("close", () => this.room.replaceChildren());
  }

  open(picture: ShownPicture): void {
    this.show(imageOf(this.doc, picture, picture), picture);
  }

  /** Shows an element that has the picture in its actual size. */
  show(element: HTMLElement, picture: Size): void {
    this.room.replaceChildren(element);
    const view = this.doc.defaultView;
    this.actual.hidden =
      !view || (picture.width <= view.innerWidth && picture.height <= view.innerHeight);
    this.showActual(false);
    this.element.showModal();
  }

  close(): void {
    if (this.element.open) this.element.close();
  }

  private showActual(on: boolean): void {
    this.element.toggleAttribute("data-actual", on);
    // The button says what a press does, so it has no pressed state.
    this.actual.textContent = this.texts.say(on ? "picture.fit" : "picture.actual_size");
  }
}

/** The pictures of a message of the owner, each a button that opens it, in their order (`PIC-7`). */
export function picturesElement(
  doc: Document,
  texts: Texts,
  pictures: readonly ShownPicture[],
  open: (picture: ShownPicture) => void,
): HTMLElement {
  const row = doc.createElement("div");
  row.dataset["role"] = "pictures";
  row.lang = texts.language;
  pictures.forEach((picture, index) => {
    const label = texts.say("picture.open", { number: index + 1, count: pictures.length });
    row.append(pictureButton(doc, texts, picture, label, open));
  });
  return row;
}

/**
 * A picture as a button that opens it; `label` is its name for a screen reader. When the picture is not loaded, the
 * words that say so are the name instead, or are added to a name that is `lasting`.
 */
export function pictureButton(
  doc: Document,
  texts: Texts,
  picture: ShownPicture,
  label: string,
  open: (picture: ShownPicture) => void,
  lasting = false,
): HTMLButtonElement {
  const button = doc.createElement("button");
  button.type = "button";
  button.dataset["role"] = "picture";
  button.setAttribute("aria-haspopup", "dialog");
  const image = imageOf(doc, picture, thumbnailSize(picture));
  const failed = mark(doc, "picture-failed", texts.say("picture.not_loaded"));
  failed.lang = texts.language;
  const show = (broken: boolean): void => {
    button.toggleAttribute("data-broken", broken);
    failed.hidden = !broken;
    if (broken && !lasting) button.removeAttribute("aria-label");
    else button.setAttribute("aria-label", label);
    if (broken && lasting) button.setAttribute("aria-description", failed.textContent);
    else button.removeAttribute("aria-description");
  };
  show(false);
  image.addEventListener("error", () => show(true));
  image.addEventListener("load", () => show(false));
  button.addEventListener("click", () => {
    // The connection may be back: the same address is asked for once more.
    if (picture.address === undefined) return;
    if (button.hasAttribute("data-broken")) image.src = picture.address;
    else open(picture);
  });
  button.append(image, failed);
  return button;
}

/** What is said of an image without a description whose picture is in the answer already (`MD-22`). */
export function pictureWord(doc: Document, texts: Texts): HTMLElement {
  const word = doc.createElement("span");
  word.textContent = texts.say("picture");
  word.lang = texts.language;
  return word;
}

/** The line that says why a picture of an answer is not shown (`PIC-28`). */
export function pictureProblem(doc: Document, texts: Texts, problem: PictureProblem): HTMLElement {
  const line = mark(doc, "picture-problem", texts.say(`picture.problem_${problem}`));
  line.dataset["problem"] = problem;
  line.lang = texts.language;
  return line;
}

/**
 * The pictures inside one text of an answer. Each keeps its element while the text around it is built anew, so that it
 * is not loaded again with every word that comes.
 */
export class TextPictures {
  private readonly buttons = new Map<string, HTMLButtonElement>();

  constructor(
    readonly doc: Document,
    readonly texts: Texts,
    private readonly open: (picture: ShownPicture) => void,
  ) {}

  button(picture: ShownPicture, description: string): HTMLButtonElement {
    // The id in the address is of this image alone.
    const key = picture.address ?? "";
    let button = this.buttons.get(key);
    if (!button) {
      const label = description || this.texts.say("picture");
      button = pictureButton(this.doc, this.texts, picture, label, this.open, true);
      if (!description) button.lang = this.texts.language;
      this.buttons.set(key, button);
    }
    return button;
  }
}

/** Its size is known before it is loaded, so that nothing around it moves (`UI-38`). */
function imageOf(doc: Document, picture: ShownPicture, size: Size): HTMLImageElement {
  const image = doc.createElement("img");
  image.alt = "";
  image.width = size.width;
  image.height = size.height;
  // A message on its way has no address yet; its picture is a place of the right size.
  if (picture.address !== undefined) image.src = picture.address;
  return image;
}
