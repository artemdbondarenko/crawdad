import { parseAnswer, type MarkdownBlock, type MarkdownInline, type Texts } from "@crawdad/shared";

/** UI-56: search by position, since two questions can have exactly the same text. */
export function questionIndex(
  items: HTMLCollection,
  top: number,
  bottom: number,
): number | undefined {
  let start = 0,
    end = items.length;
  while (start < end) {
    const mid = Math.floor((start + end) / 2);
    if ((items[mid] as Element).getBoundingClientRect().bottom <= top) start = mid + 1;
    else end = mid;
  }
  for (let i = start; i < items.length; i++) {
    const item = items[i] as Element;
    if (item.getBoundingClientRect().top >= bottom || item.getAttribute("data-kind") === "user")
      return undefined;
    if (item.getAttribute("data-kind") === "agent") {
      for (let j = start - 1; j >= 0; j--) {
        if (items[j]?.getAttribute("data-kind") === "user") return j;
      }
      return undefined;
    }
  }
  return undefined;
}

function words(parts: MarkdownInline[]): string {
  return parts
    .map((part) => {
      if ("text" in part) return part.text;
      // A question has no pictures of the agent.
      if (!("children" in part)) return "";
      const label = words(part.children);
      return part.kind === "link" ? label + " (" + part.href + ")" : label;
    })
    .join("");
}

/** Take only the question, without the labels and controls of its rendered blocks. */
function plain(blocks: MarkdownBlock[]): string {
  return blocks
    .map((block) => {
      switch (block.kind) {
        case "code":
          return block.text;
        case "list":
          return block.items.map(plain).join("\n");
        case "quote":
          return plain(block.children);
        default:
          return words(block.children);
      }
    })
    .join("\n");
}

export class PinnedQuestion {
  readonly root: HTMLElement;
  readonly bar: HTMLElement;
  private readonly label: HTMLElement;
  private readonly expand: HTMLButtonElement;
  private readonly dialog: HTMLDialogElement;
  private readonly full: HTMLElement;
  private target: Element | undefined;
  private version: string | undefined;
  private width = 0;

  constructor(
    doc: Document,
    private readonly texts: Texts,
  ) {
    this.root = doc.createElement("div");
    this.root.dataset["role"] = "question-anchor";
    this.bar = doc.createElement("div");
    this.bar.dataset["role"] = "pinned-question";
    this.bar.hidden = true;
    const jump = doc.createElement("button");
    jump.type = "button";
    jump.dataset["role"] = "jump-question";
    jump.addEventListener("click", () => this.target?.scrollIntoView({ block: "start" }));
    this.label = doc.createElement("span");
    this.label.lang = "";
    jump.append(this.label);

    this.expand = doc.createElement("button");
    this.expand.type = "button";
    this.expand.dataset["role"] = "expand-question";
    this.expand.textContent = texts.say("conversation.expand");
    this.expand.setAttribute("aria-haspopup", "dialog");
    this.expand.addEventListener("click", () => {
      this.full.textContent = this.label.textContent;
      this.full.lang = this.label.lang;
      this.dialog.showModal();
      this.full.scrollTop = 0;
    });
    this.bar.append(jump, this.expand);

    this.dialog = doc.createElement("dialog");
    this.dialog.dataset["role"] = "full-question";
    this.dialog.setAttribute("aria-label", texts.say("conversation.question"));
    this.full = doc.createElement("div");
    this.full.lang = "";
    const close = doc.createElement("button");
    close.type = "button";
    close.textContent = texts.say("conversation.close");
    close.addEventListener("click", () => this.dialog.close());
    this.dialog.append(this.full, close);
    this.root.append(this.bar, this.dialog);
  }

  show(target: Element, text: string, version: string | undefined): void {
    const changed = this.target !== target || this.version !== version;
    if (changed) {
      this.target = target;
      this.version = version;
      const blocks = parseAnswer(text, version);
      // A message with pictures alone has no text (PIC-7).
      this.label.textContent =
        text === "" ? this.texts.say("picture") : blocks ? plain(blocks) : text;
      this.label.lang = text === "" ? this.texts.language : "";
    }
    const hidden = this.bar.hidden;
    if (hidden) this.bar.hidden = false;
    if (changed || hidden || this.width !== this.bar.clientWidth) this.measure();
  }

  /** UI-57: the button must not cause the overflow that makes it appear. */
  measure(): void {
    this.width = this.bar.clientWidth;
    this.expand.hidden = true;
    if (this.label.scrollHeight > this.label.clientHeight) this.expand.hidden = false;
  }

  reset(): void {
    this.target = undefined;
    this.bar.hidden = true;
    this.label.textContent = "";
    if (this.dialog.open) this.dialog.close();
    this.full.textContent = "";
  }
}
