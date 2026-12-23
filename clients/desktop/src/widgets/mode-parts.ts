import { modeProperties, modeWarnings, type Mode, type Texts } from "@crawdad/shared";
import { nameNodes, phraseNodes } from "./marks";

/** The properties of a mode in words, one per line (`UI-28`, `UI-31`). */
export function propertiesElement(doc: Document, texts: Texts, mode: Mode): HTMLUListElement {
  return lines(doc, "mode-properties", modeProperties(texts, mode));
}

/**
 * The warning before a free mode (`UI-29`), with one button that goes on and one that does not; it
 * sends nothing by itself. `action` is what the owner confirms, `hold` guards the button that goes on.
 */
export function confirmElement(
  doc: Document,
  texts: Texts,
  mode: Mode,
  action: "switch" | "start_new",
  confirm: () => void,
  cancel: () => void,
  hold: (button: HTMLButtonElement) => void,
): HTMLElement {
  const box = doc.createElement("section");
  box.dataset["role"] = "mode-confirm";
  const title = doc.createElement("p");
  title.dataset["role"] = "mode-confirm-title";
  title.append(
    ...phraseNodes(
      doc,
      texts.compose(`mode.${action}_question`, { mode: nameNodes(doc, texts, mode.label) }),
    ),
  );
  const words: (string | Node[])[] = texts.compose(`mode.${action}`, {
    mode: nameNodes(doc, texts, mode.label),
  });
  const yes = button(doc, phraseNodes(doc, words), confirm, hold);
  yes.dataset["role"] = "mode-confirm-yes";
  const no = button(doc, texts.say("mode.cancel"), cancel);
  no.dataset["role"] = "mode-confirm-no";
  box.append(title, lines(doc, "mode-warnings", modeWarnings(texts, mode)), yes, no);
  return box;
}

/** A button; `hold` guards it before it gets its own listener (`UI-39`). */
export function button(
  doc: Document,
  words: string | readonly Node[],
  click: () => void,
  hold?: (button: HTMLButtonElement) => void,
): HTMLButtonElement {
  const element = doc.createElement("button");
  element.type = "button";
  element.append(...(typeof words === "string" ? [words] : words));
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
