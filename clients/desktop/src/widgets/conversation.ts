import type { AnswerItem, Conversation, ConversationEntry } from "@crawdad/shared";
import {
  CUT_LINE,
  detailsPieces,
  markText,
  sizeLine,
  sizeOf,
  titlePieces,
  withoutCut,
  type Piece,
} from "../details";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/** UI-19: the label each entry starts with; it comes from the kind of the entry, never from its text. */
const KIND_LABELS: Record<ConversationEntry["kind"], string> = {
  user: "You",
  agent: "Agent",
  notice: "Notice",
  error: "Error",
};

/** `conversation`: the entries with their tool calls and requests (`UI-3`, `UI-12`–`UI-14`, `UI-19`). */
export class ConversationWidget extends Widget {
  private readonly list = this.ownerDocument.createElement("ol");
  private connection: ChatConnection | undefined;

  protected build({ connection }: WidgetContext): void {
    this.connection = connection;
    this.list.dataset["role"] = "messages";
    this.append(this.list);
  }

  protected override show(conversation: Conversation): void {
    const connection = this.connection;
    if (!connection) return;
    const doc = this.ownerDocument;
    this.list.replaceChildren(
      ...conversation.entries.map((entry) => entryElement(doc, entry, connection)),
    );
    this.list.hidden = PAIRING_STATES.has(conversation.state);
  }
}

/**
 * One line of the conversation, starting with the label of its kind (`UI-19`). An answer shows its tool
 * calls and requests first (`UI-12`, `UI-14`), then its text; everything the agent sent is a text node,
 * never markup (`UI-11`).
 */
function entryElement(
  doc: Document,
  entry: ConversationEntry,
  connection: ChatConnection,
): HTMLLIElement {
  const item = doc.createElement("li");
  item.dataset["kind"] = entry.kind;
  item.append(mark(doc, "kind-label", KIND_LABELS[entry.kind]));
  if (entry.kind !== "agent") {
    item.append(entry.text);
    return item;
  }
  item.append(...entry.items.map((part) => answerItemElement(doc, part, connection)), entry.text);
  if (entry.interrupted) {
    // Cut off by a lost connection: marked, and no longer shown as still arriving (UI-9).
    item.dataset["interrupted"] = "";
    item.append(" ", mark(doc, "interrupted", "Interrupted"));
  } else if (entry.stopped) {
    // UI-15: the owner stopped it.
    item.dataset["stopped"] = "";
    item.append(" ", mark(doc, "stopped", "Stopped"));
  } else if (!entry.complete) {
    item.dataset["pending"] = "";
  }
  return item;
}

function mark(doc: Document, role: string, text: string): HTMLSpanElement {
  const span = doc.createElement("span");
  span.dataset["role"] = role;
  span.textContent = text;
  return span;
}

/**
 * A tool call is one line, "title — status" (`UI-14`). A request shows the size of its details, its
 * title, all of its details with runs and direction characters as marks, then one button per option
 * (`UI-12`); allowing buttons and declining ones differ by `data-option-kind`. Once the request is answered or
 * closed, all its buttons are disabled and the chosen one is marked (`UI-13`).
 */
function answerItemElement(
  doc: Document,
  part: AnswerItem,
  connection: ChatConnection,
): HTMLElement {
  if (part.kind === "tool") {
    const line = doc.createElement("div");
    line.dataset["role"] = "tool";
    line.dataset["toolKind"] = part.toolKind;
    line.dataset["status"] = part.status;
    line.textContent = `${part.title} — ${part.status}`;
    return line;
  }
  const box = doc.createElement("section");
  box.dataset["role"] = "request";
  box.dataset["state"] = part.state;
  box.dataset["toolKind"] = part.toolKind;

  const { shown, cut } = withoutCut(part.details);
  const size = doc.createElement("p");
  size.dataset["role"] = "request-size";
  if (cut) size.dataset["cut"] = "";
  size.textContent = sizeLine(sizeOf(shown), cut);
  box.append(size);

  const title = doc.createElement("p");
  title.dataset["role"] = "request-title";
  title.append(...pieceNodes(doc, titlePieces(part.title)));
  box.append(title);

  if (part.details !== "") {
    const details = doc.createElement("pre");
    details.dataset["role"] = "request-details";
    details.append(...pieceNodes(doc, detailsPieces(shown)));
    if (cut) details.append(mark(doc, "cut", CUT_LINE));
    box.append(details);
  }

  const options = doc.createElement("div");
  options.dataset["role"] = "request-options";
  for (const option of part.options) {
    const choice = doc.createElement("button");
    choice.type = "button";
    choice.dataset["option"] = option.id;
    choice.dataset["optionKind"] = option.kind;
    choice.textContent = option.label;
    choice.disabled = part.state !== "open";
    if (part.chosenOptionId === option.id) {
      choice.dataset["chosen"] = "";
      choice.setAttribute("aria-pressed", "true");
    }
    choice.addEventListener("click", () => connection.answer(part.requestId, option.id));
    options.append(choice);
  }
  box.append(options);
  return box;
}

/** Text pieces as text nodes, marks as elements of their own, so the agent cannot send a mark. */
function pieceNodes(doc: Document, pieces: readonly Piece[]): Node[] {
  return pieces.map((piece) => {
    if (piece.kind === "text") return doc.createTextNode(piece.text);
    const element = mark(
      doc,
      piece.kind === "direction" ? "direction" : "collapsed",
      markText(piece),
    );
    if (piece.kind !== "direction") element.dataset["run"] = piece.kind;
    return element;
  });
}
