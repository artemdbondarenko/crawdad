import type { ButtonGuard } from "./guard";

/** An entry of the menu; `key` tells it from the others (`UI-39`). */
export interface MenuEntry {
  readonly key: string;
  readonly words: string;
  readonly act: () => void;
  /** It is there and cannot be chosen now. */
  readonly disabled?: boolean;
  /** It stands apart from those above it. */
  readonly apart?: boolean;
}

/**
 * The menu of one chat (`UI-60`). It stands in the row of its chat, so it goes where the row goes and acts on that
 * chat whatever the list does. Its entries do nothing at first (`UI-39`), and the focus goes to the menu, not to an
 * entry: the arrows choose one.
 */
export class ChatMenu {
  readonly element: HTMLElement;
  private readonly entries: readonly HTMLButtonElement[];
  private readonly outside = (event: Event): void => {
    const { target } = event;
    if (target instanceof Node && (this.element.contains(target) || this.opener.contains(target))) {
      return;
    }
    this.close();
  };

  /** `closed` is called once, however the menu is closed. */
  constructor(
    private readonly opener: HTMLButtonElement,
    name: string,
    entries: readonly MenuEntry[],
    guard: ButtonGuard,
    private readonly closed: () => void,
  ) {
    const doc = opener.ownerDocument;
    this.element = doc.createElement("div");
    this.element.dataset["role"] = "chat-menu";
    this.element.setAttribute("role", "menu");
    this.element.setAttribute("aria-label", name);
    this.element.tabIndex = -1;
    this.entries = entries.map(({ key, words, act, disabled = false, apart = false }) => {
      const entry = doc.createElement("button");
      entry.type = "button";
      entry.dataset["role"] = "chat-menu-entry";
      entry.dataset["action"] = key;
      entry.setAttribute("role", "menuitem");
      entry.tabIndex = -1;
      entry.textContent = words;
      entry.disabled = disabled;
      entry.toggleAttribute("data-apart", apart);
      // The menu of another chat, or the same one opened again, is a new button.
      guard.hold(entry, `chat-menu-${key}`);
      guard.renew(`chat-menu-${key}`);
      entry.addEventListener("click", () => {
        this.close(true);
        act();
      });
      return entry;
    });
    this.element.append(...this.entries);
    this.element.addEventListener("keydown", (event) => this.key(event));
    this.element.addEventListener("contextmenu", (event) => {
      event.preventDefault();
      event.stopPropagation();
    });
  }

  /** Shows the menu after its button. */
  open(): void {
    this.opener.after(this.element);
    this.opener.setAttribute("aria-expanded", "true");
    this.element.ownerDocument.addEventListener("pointerdown", this.outside, true);
    this.element.focus({ preventScroll: true });
    this.element.scrollIntoView({ block: "nearest" });
  }

  /** Takes the menu off the page; with `back`, the focus goes to the button that opened it. */
  close(back = false): void {
    if (!this.element.parentNode) return;
    this.element.ownerDocument.removeEventListener("pointerdown", this.outside, true);
    this.element.remove();
    this.opener.setAttribute("aria-expanded", "false");
    if (back) this.opener.focus({ preventScroll: true });
    this.closed();
  }

  /** Whether the entry `key`, if the menu has it, can be chosen from now on. */
  setDisabled(key: string, disabled: boolean): void {
    const entry = this.entries.find((candidate) => candidate.dataset["action"] === key);
    if (!entry || entry.disabled === disabled) return;
    // A disabled button would keep the keys from the menu.
    if (entry === entry.ownerDocument.activeElement) this.element.focus({ preventScroll: true });
    entry.disabled = disabled;
  }

  private key(event: KeyboardEvent): void {
    const entries = this.entries.filter((entry) => !entry.disabled);
    const at = entries.findIndex((entry) => entry === this.element.ownerDocument.activeElement);
    let next: number;
    switch (event.key) {
      case "ArrowDown":
        next = (at + 1) % entries.length;
        break;
      case "ArrowUp":
        next = at <= 0 ? entries.length - 1 : at - 1;
        break;
      case "Home":
        next = 0;
        break;
      case "End":
        next = entries.length - 1;
        break;
      case "Escape":
        event.preventDefault();
        event.stopPropagation();
        this.close(true);
        return;
      case "Tab":
        // From the button on, as if the menu had not been there.
        this.close(true);
        return;
      default:
        return;
    }
    event.preventDefault();
    entries[next]?.focus();
  }
}
