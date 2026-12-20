import { modeProperties, modeWarnings, type Mode } from "@crawdad/shared";

/** The properties of a mode in words, one per line (`UI-28`, `UI-31`). */
export function propertiesElement(doc: Document, mode: Mode): HTMLUListElement {
  return lines(doc, "mode-properties", modeProperties(mode));
}

/**
 * The warning before a free mode (`UI-29`), with one button that goes on and one that does not; it
 * sends nothing by itself. `action` names what the owner confirms, `hold` guards the button that goes on.
 */
export function confirmElement(
  doc: Document,
  mode: Mode,
  action: string,
  confirm: () => void,
  cancel: () => void,
  hold: (button: HTMLButtonElement) => void,
): HTMLElement {
  const box = doc.createElement("section");
  box.dataset["role"] = "mode-confirm";
  const title = doc.createElement("p");
  title.dataset["role"] = "mode-confirm-title";
  title.textContent = `${action}?`;
  const yes = button(doc, action, confirm, hold);
  yes.dataset["role"] = "mode-confirm-yes";
  const no = button(doc, "Cancel", cancel);
  no.dataset["role"] = "mode-confirm-no";
  box.append(title, lines(doc, "mode-warnings", modeWarnings(mode)), yes, no);
  return box;
}

/** A button; `hold` guards it before it gets its own listener (`UI-39`). */
export function button(
  doc: Document,
  text: string,
  click: () => void,
  hold?: (button: HTMLButtonElement) => void,
): HTMLButtonElement {
  const element = doc.createElement("button");
  element.type = "button";
  element.textContent = text;
  hold?.(element);
  element.addEventListener("click", click);
  return element;
}

function lines(doc: Document, role: string, texts: readonly string[]): HTMLUListElement {
  const list = doc.createElement("ul");
  list.dataset["role"] = role;
  for (const text of texts) {
    const item = doc.createElement("li");
    item.textContent = text;
    list.append(item);
  }
  return list;
}
