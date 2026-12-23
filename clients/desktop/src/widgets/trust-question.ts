import type { Texts, TrustItem, TrustQuestion } from "@crawdad/shared";
import { CHANGES_CUT_LINE, detailsPieces, withoutCut } from "../details";
import { errorWords } from "./error-words";
import { mark, nameNodes, phraseNodes, pieceNodes } from "./marks";
import { button } from "./mode-parts";

/** What the owner can do with the question. */
export interface TrustChoices {
  trust(): void;
  decline(): void;
  askAgain(): void;
  /** Guards **Trust** (`UI-39`). */
  hold(button: HTMLButtonElement): void;
}

/**
 * The question whether the owner trusts the folder (`UI-35`), with the buttons after everything it shows
 * (`UI-36`). Paths, names and lines come from the repository: they are text nodes, with the marks of `UI-12`.
 */
export function questionElements(
  doc: Document,
  texts: Texts,
  question: TrustQuestion,
  choices: TrustChoices,
): HTMLElement[] {
  const title = paragraph(doc, "trust-title", texts.say("trust.question"));
  const parts: HTMLElement[] = [title];
  if (question.problem !== undefined) {
    const problem = paragraph(doc, "trust-problem");
    problem.append(...errorWords(doc, texts, question.problem));
    parts.push(problem);
  }
  if (question.adapter === undefined || question.folder === undefined) {
    if (question.problem === undefined) {
      parts.push(paragraph(doc, "trust-reading", texts.say("trust.reading")));
    } else {
      // UI-37: what cannot be shown cannot be trusted.
      parts.push(
        actions(doc, texts, button(doc, texts.say("trust.again"), choices.askAgain), choices),
      );
    }
    return parts;
  }

  const folder = paragraph(doc, "trust-folder");
  folder.append(...pieceNodes(doc, texts, detailsPieces(question.folder)));
  const agent = paragraph(doc, "trust-adapter");
  agent.append(
    ...phraseNodes(
      doc,
      texts.compose("trust.agent", { agent: nameNodes(doc, texts, question.adapter) }),
    ),
  );
  parts.push(agent, folder);
  const instructs = ({ kind }: TrustItem): boolean => kind === "skill" || kind === "instructions";
  parts.push(
    ...group(
      doc,
      texts,
      texts.say("trust.commands"),
      question.items.filter((item) => !instructs(item)),
    ),
    ...group(doc, texts, texts.say("trust.instructions"), question.items.filter(instructs)),
  );
  const { unchanged } = question;
  if (unchanged > 0) {
    parts.push(
      paragraph(doc, "trust-unchanged", texts.say("trust.unchanged", { items: unchanged })),
    );
  } else if (question.items.length === 0) {
    parts.push(paragraph(doc, "trust-empty", texts.say("trust.empty")));
  }
  parts.push(paragraph(doc, "trust-unchecked", texts.say("trust.unchecked")));
  const trust = button(doc, texts.say("trust.give"), choices.trust, choices.hold);
  trust.dataset["role"] = "trust-give";
  trust.disabled = !question.canTrust;
  parts.push(actions(doc, texts, trust, choices));
  return parts;
}

/** What stays after **Don't trust** (`UI-36`). */
export function declinedElements(
  doc: Document,
  texts: Texts,
  showAgain: () => void,
): HTMLElement[] {
  const again = button(doc, texts.say("trust.show"), showAgain);
  again.dataset["role"] = "trust-show";
  return [paragraph(doc, "trust-declined", texts.say("trust.declined")), again];
}

function actions(
  doc: Document,
  texts: Texts,
  first: HTMLButtonElement,
  choices: TrustChoices,
): HTMLElement {
  const box = doc.createElement("div");
  box.dataset["role"] = "trust-actions";
  const decline = button(doc, texts.say("trust.decline"), choices.decline);
  decline.dataset["role"] = "trust-decline";
  if (first.dataset["role"] === undefined) first.dataset["role"] = "trust-again";
  box.append(first, decline);
  return box;
}

function group(
  doc: Document,
  texts: Texts,
  title: string,
  items: readonly TrustItem[],
): HTMLElement[] {
  if (items.length === 0) return [];
  const list = doc.createElement("ul");
  list.dataset["role"] = "trust-items";
  list.append(...items.map((item) => itemElement(doc, texts, item)));
  return [paragraph(doc, "trust-group", title), list];
}

function itemElement(doc: Document, texts: Texts, item: TrustItem): HTMLElement {
  const element = doc.createElement("li");
  element.dataset["trustKind"] = item.kind;
  element.dataset["change"] = item.change;
  const path = doc.createElement("code");
  path.dataset["role"] = "trust-path";
  path.append(...pieceNodes(doc, texts, detailsPieces(item.path)));
  let words: (string | Node[])[];
  if (item.name === undefined) {
    words = texts.compose(`trust.item.${item.kind}`, { path: [path] });
  } else {
    const name = doc.createElement("strong");
    name.dataset["role"] = "trust-name";
    name.append(...pieceNodes(doc, texts, detailsPieces(item.name)));
    words = texts.compose(`trust.item_named.${item.kind}`, { name: [name], path: [path] });
  }
  const change = mark(doc, "trust-change", texts.say(`trust.change.${item.change}`));
  element.append(change, " ", ...phraseNodes(doc, words));
  if (item.link === "outside") {
    element.append(" ", mark(doc, "trust-outside", texts.say("trust.outside")));
  }
  if (!item.checked)
    element.append(" ", mark(doc, "trust-not-checked", texts.say("trust.not_checked")));
  if (item.diff !== undefined && item.diff !== "") {
    const diff = doc.createElement("pre");
    diff.dataset["role"] = "trust-diff";
    const { shown, cut } = withoutCut(item.diff, CHANGES_CUT_LINE);
    diff.append(...pieceNodes(doc, texts, detailsPieces(shown)));
    // The same words anywhere else are the text of the file.
    if (cut) diff.append(mark(doc, "cut", texts.say("trust.changes_cut")));
    element.append(diff);
  }
  return element;
}

function paragraph(doc: Document, role: string, text = ""): HTMLParagraphElement {
  const element = doc.createElement("p");
  element.dataset["role"] = role;
  element.textContent = text;
  return element;
}
