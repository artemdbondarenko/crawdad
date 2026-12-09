import {
  appTitle,
  pairDevice,
  pairingCodeFromHash,
  type AnswerItem,
  type ConnectionState,
  type Conversation,
  type ConversationEntry,
  type PairFetch,
  type ServiceConnection,
} from "@crawdad/shared";
import {
  CUT_LINE,
  detailsPieces,
  markText,
  sizeLine,
  sizeOf,
  titlePieces,
  withoutCut,
  type Piece,
} from "./details";

/** The part of the connection the page uses; tests pass a fake one. */
export type ChatConnection = Pick<
  ServiceConnection,
  "conversation" | "subscribe" | "send" | "start" | "answer" | "stop"
>;

/** What the page needs besides the connection; each defaults to the browser's own. */
export interface PageDependencies {
  fetch?: PairFetch;
  /** Loads the page again for New chat (`UI-16`); `location.reload()` by default. */
  reload?: () => void;
}

const STATE_LABELS: Record<ConnectionState, string> = {
  connecting: "Connecting…",
  connected: "Connected",
  lost: "Connection lost",
  unpaired: "This device is not paired",
  revoked: "This device was unpaired",
  wrong_address: "Open this page at the address Crawdad prints when it starts",
};

/** UI-19: the label each entry starts with; it comes from the kind of the entry, never from its text. */
const KIND_LABELS: Record<ConversationEntry["kind"], string> = {
  user: "You",
  agent: "Agent",
  notice: "Notice",
  error: "Error",
};

/** States in which the page shows the pairing screen instead of the chat. */
const PAIRING_STATES: ReadonlySet<ConnectionState> = new Set(["unpaired", "revoked"]);

/**
 * Renders the desktop client into `root`: the connection state, then either the conversation with a
 * text field or, while the device is not paired, the pairing screen. A `#pair=<code>` link only fills
 * the code field and is removed from the address; the code is sent when the owner presses the button.
 */
export function render(
  root: HTMLElement,
  doc: Document,
  connection: ChatConnection,
  dependencies: PageDependencies = {},
): void {
  const title = appTitle("desktop");
  doc.title = title;

  const heading = doc.createElement("h1");
  heading.textContent = title;

  const status = doc.createElement("p");
  status.dataset["role"] = "status";

  // UI-16: asks nothing; closing the connection ends the old session in the service.
  const newChat = doc.createElement("button");
  newChat.type = "button";
  newChat.dataset["role"] = "new-chat";
  newChat.textContent = "New chat";
  const reload = dependencies.reload ?? (() => doc.defaultView?.location.reload());
  newChat.addEventListener("click", () => reload());

  const messages = doc.createElement("ol");
  messages.dataset["role"] = "messages";

  const form = doc.createElement("form");
  form.dataset["role"] = "chat";
  // UI-18: several lines; autocomplete off keeps the browser from restoring the text after a reload.
  const input = doc.createElement("textarea");
  input.name = "text";
  input.autocomplete = "off";
  input.setAttribute("aria-label", "Message");
  const button = doc.createElement("button");
  button.type = "submit";
  button.textContent = "Send";
  // UI-15: shown while an answer is under way and the agent can stop it.
  const stop = doc.createElement("button");
  stop.type = "button";
  stop.dataset["role"] = "stop";
  stop.textContent = "Stop";
  stop.addEventListener("click", () => connection.stop());
  form.append(input, button, stop);

  form.addEventListener("submit", (event) => {
    event.preventDefault();
    const text = input.value.trim();
    if (text !== "" && connection.send(text)) input.value = "";
  });

  // UI-18: a plain Enter stays a line break; Ctrl+Enter or Cmd+Enter sends, not while composing.
  input.addEventListener("keydown", (event) => {
    if (event.key !== "Enter" || !(event.ctrlKey || event.metaKey)) return;
    if (event.isComposing || input.disabled) return;
    event.preventDefault();
    form.requestSubmit();
  });

  const pairing = pairingForm(doc, connection, dependencies.fetch);

  const show = (conversation: Conversation): void => {
    status.dataset["state"] = conversation.state;
    status.textContent = STATE_LABELS[conversation.state];

    messages.replaceChildren(
      ...conversation.entries.map((entry) => entryElement(doc, entry, connection)),
    );

    input.disabled = !conversation.canSend;
    button.disabled = !conversation.canSend;
    stop.hidden = !conversation.canStop;

    const pairingShown = PAIRING_STATES.has(conversation.state);
    pairing.hidden = !pairingShown;
    newChat.hidden = pairingShown;
    messages.hidden = pairingShown;
    form.hidden = pairingShown;
  };

  root.replaceChildren(heading, status, newChat, pairing, messages, form);
  show(connection.conversation);
  connection.subscribe(show);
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
 * (`UI-12`); allowing buttons and declining ones differ by class. Once the request is answered or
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
    choice.className = option.kind.startsWith("allow") ? "allow" : "reject";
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

/** The pairing screen: the code field, the button and the error line. Fills the code from a link. */
function pairingForm(
  doc: Document,
  connection: ChatConnection,
  fetchPair: PairFetch | undefined,
): HTMLFormElement {
  const form = doc.createElement("form");
  form.dataset["role"] = "pairing";

  const hint = doc.createElement("p");
  hint.textContent = "Run crawdad pair on the computer with Crawdad and enter the code it shows.";

  const code = doc.createElement("input");
  code.name = "code";
  code.inputMode = "numeric";
  code.autocomplete = "one-time-code";
  code.maxLength = 6;
  code.placeholder = "6-digit code";
  code.setAttribute("aria-label", "Pairing code");

  const button = doc.createElement("button");
  button.type = "submit";
  button.textContent = "Pair this device";

  const error = doc.createElement("p");
  error.dataset["role"] = "pairing-error";
  error.setAttribute("role", "alert");

  form.append(hint, code, button, error);

  const view = doc.defaultView;
  const linked = view ? pairingCodeFromHash(view.location.hash) : undefined;
  if (view && linked !== undefined) {
    code.value = linked;
    // Keeps the code out of bookmarks and the address bar; path and query stay.
    const { pathname, search } = view.location;
    view.history.replaceState(view.history.state, "", pathname + search);
  }

  form.addEventListener("submit", (event) => {
    event.preventDefault();
    const entered = code.value.trim();
    if (entered === "") {
      error.textContent = "Enter the 6-digit code";
      return;
    }
    error.textContent = "";
    button.disabled = true;
    void pairDevice(entered, fetchPair).then((result) => {
      button.disabled = false;
      if (result.paired) {
        code.value = "";
        connection.start();
      } else {
        error.textContent = result.error;
      }
    });
  });

  return form;
}
