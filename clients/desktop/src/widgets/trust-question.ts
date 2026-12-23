import type { Texts, TrustItem, TrustQuestion } from "@crawdad/shared";
import { detailsPieces } from "../details";
import { mark, pieceNodes } from "./marks";
import { button } from "./mode-parts";

const KINDS: Record<TrustItem["kind"], string> = {
  hook: "Hook",
  mcp_server: "MCP server",
  rule: "Rule",
  environment: "Environment variable",
  settings: "Settings",
  skill: "Skill",
  instructions: "Instructions",
};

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
  const title = paragraph(doc, "trust-title", "Do you trust this folder?");
  const parts: HTMLElement[] = [title];
  if (question.problem !== undefined) {
    const problem = paragraph(doc, "trust-problem");
    problem.append(...pieceNodes(doc, texts, detailsPieces(question.problem)));
    parts.push(problem);
  }
  if (question.adapter === undefined || question.folder === undefined) {
    if (question.problem === undefined) {
      parts.push(paragraph(doc, "trust-reading", "Reading what the agent finds there…"));
    } else {
      // UI-37: what cannot be shown cannot be trusted.
      parts.push(actions(doc, button(doc, "Try again", choices.askAgain), choices));
    }
    return parts;
  }

  const folder = paragraph(doc, "trust-folder");
  folder.append(...pieceNodes(doc, texts, detailsPieces(question.folder)));
  parts.push(paragraph(doc, "trust-adapter", `Agent: ${question.adapter}. Folder:`), folder);
  const instructs = ({ kind }: TrustItem): boolean => kind === "skill" || kind === "instructions";
  parts.push(
    ...group(
      doc,
      texts,
      "Can run or allow commands",
      question.items.filter((item) => !instructs(item)),
    ),
    ...group(doc, texts, "Instructions and skills", question.items.filter(instructs)),
  );
  const { unchanged } = question;
  if (unchanged > 0) {
    const items = unchanged === 1 ? "1 item is" : `${unchanged} items are`;
    parts.push(paragraph(doc, "trust-unchanged", `${items} as you trusted before.`));
  } else if (question.items.length === 0) {
    parts.push(paragraph(doc, "trust-empty", "The agent found no configuration here."));
  }
  parts.push(
    paragraph(
      doc,
      "trust-unchecked",
      "Not checked: scripts, imports and files that these refer to, instructions in subfolders, " +
        "Git hooks and build scripts. The agent may run them.",
    ),
  );
  const trust = button(doc, "Trust", choices.trust, choices.hold);
  trust.dataset["role"] = "trust-give";
  trust.disabled = !question.canTrust;
  parts.push(actions(doc, trust, choices));
  return parts;
}

/** What stays after **Don't trust** (`UI-36`). */
export function declinedElements(doc: Document, showAgain: () => void): HTMLElement[] {
  const again = button(doc, "Show the question", showAgain);
  again.dataset["role"] = "trust-show";
  return [
    paragraph(doc, "trust-declined", "The agent does not run in a folder you do not trust."),
    again,
  ];
}

function actions(doc: Document, first: HTMLButtonElement, choices: TrustChoices): HTMLElement {
  const box = doc.createElement("div");
  box.dataset["role"] = "trust-actions";
  const decline = button(doc, "Don't trust", choices.decline);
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
  element.append(mark(doc, "trust-change", item.change), ` ${KINDS[item.kind]} `);
  if (item.name !== undefined) {
    const name = doc.createElement("strong");
    name.dataset["role"] = "trust-name";
    name.append(...pieceNodes(doc, texts, detailsPieces(item.name)));
    element.append(name, " in ");
  }
  const path = doc.createElement("code");
  path.dataset["role"] = "trust-path";
  path.append(...pieceNodes(doc, texts, detailsPieces(item.path)));
  element.append(path);
  if (item.link === "outside") {
    element.append(" ", mark(doc, "trust-outside", "→ outside the repository"));
  }
  if (!item.checked) element.append(" ", mark(doc, "trust-not-checked", "Not checked"));
  if (item.diff !== undefined && item.diff !== "") {
    const diff = doc.createElement("pre");
    diff.dataset["role"] = "trust-diff";
    diff.append(...pieceNodes(doc, texts, detailsPieces(item.diff)));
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
