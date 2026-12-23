import { newCheck, pairDevice, pairingCodeFromHash, type Conversation } from "@crawdad/shared";
import { phraseNodes } from "./marks";
import { PAIRING_STATES, Widget, type WidgetContext } from "./widget";

/** The command that gives a code; it is the same in every language. */
const PAIR_COMMAND = "crawdad pair";

/** How long an answer may take before the page shows that it waits for a confirmation (`SCREEN-7`). */
const WAITING_SCREEN_AFTER_MS = 1000;

/**
 * `pairing`: the code field, the button and the error line (`SCREEN-1`). A `#pair=<code>` link only
 * fills the code field and is removed from the address; the code is sent when the owner presses the
 * button, with a new check value. When the answer takes longer than a second, the waiting screen shows
 * the check value until it comes. After pairing, the page loads again.
 */
export class PairingWidget extends Widget {
  private readonly form = this.ownerDocument.createElement("form");

  protected build({ fetch, reload }: WidgetContext): void {
    const doc = this.ownerDocument;
    const { texts } = this;
    const form = this.form;
    form.dataset["role"] = "pairing";

    const hint = doc.createElement("p");
    hint.textContent = texts.say("pairing.hint", { command: PAIR_COMMAND });

    const code = doc.createElement("input");
    code.name = "code";
    code.inputMode = "numeric";
    code.autocomplete = "one-time-code";
    code.maxLength = 6;
    code.placeholder = texts.say("pairing.code_hint");
    code.setAttribute("aria-label", texts.say("pairing.code"));

    const button = doc.createElement("button");
    button.type = "submit";
    button.textContent = texts.say("pairing.button");

    const error = doc.createElement("p");
    error.dataset["role"] = "pairing-error";
    error.setAttribute("role", "alert");

    const wait = doc.createElement("div");
    wait.dataset["role"] = "pairing-wait";
    wait.hidden = true;
    const checkLine = doc.createElement("p");
    const check = doc.createElement("strong");
    check.dataset["role"] = "pairing-check";
    checkLine.append(...phraseNodes(doc, texts.compose("pairing.check", { check: [check] })));
    const waitText = doc.createElement("p");
    waitText.textContent = texts.say("pairing.wait", { command: PAIR_COMMAND });
    wait.append(checkLine, waitText);

    form.append(hint, code, button, wait, error);

    const showWait = (waiting: boolean): void => {
      wait.hidden = !waiting;
      hint.hidden = waiting;
      code.hidden = waiting;
      button.hidden = waiting;
    };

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
        error.textContent = texts.say("pairing.enter_code");
        return;
      }
      error.textContent = "";
      button.disabled = true;
      const value = newCheck();
      check.textContent = value;
      const waiting = setTimeout(() => showWait(true), WAITING_SCREEN_AFTER_MS);
      void pairDevice(entered, value, fetch).then((result) => {
        clearTimeout(waiting);
        showWait(false);
        button.disabled = false;
        if (result.paired) {
          // SCREEN-4, UIPKG-4: the page loads again with the key, takes the owner's UI package and
          // connects.
          reload();
        } else {
          error.textContent = texts.say(`pairing.failure.${result.failure}`);
        }
      });
    });

    this.append(form);
  }

  protected override show(conversation: Conversation): void {
    this.form.hidden = !PAIRING_STATES.has(conversation.state);
  }
}
