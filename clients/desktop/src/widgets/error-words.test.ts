import { describe, expect, it } from "vitest";
import { textsOf, type ServiceError, type Texts } from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { errorWords } from "./error-words";

/** Every code of the protocol; the compiler finds one that is missing here. */
const CODES: Record<NonNullable<ServiceError["code"]>, true> = {
  invalid_message: true,
  unknown_cursor: true,
  unknown_chat: true,
  chat_not_open: true,
  unknown_request: true,
  unknown_option: true,
  cannot_stop: true,
  folder_untrusted: true,
  new_chat_mode_changed: true,
  chat_mode_changed: true,
  too_many_new_chats: true,
  too_many_answers: true,
  chat_not_created: true,
  fork_unavailable: true,
  timeline_unreadable: true,
  text_not_kept: true,
  picture_gone: true,
  agent_not_released: true,
  agent_failed: true,
  agent_mode_not_changed: true,
  mode_unavailable: true,
  mode_changes_too_often: true,
  mode_not_saved: true,
  new_chat_mode_not_saved: true,
  chat_not_saved: true,
  chat_busy: true,
  chat_archived: true,
  subchat_not_pinned: true,
  chat_changed: true,
  chat_deleting: true,
  agent_record_busy: true,
  agent_delete_failed: true,
  agent_delete_unknown: true,
  chat_not_deleted: true,
  device_unpaired: true,
  folder_changed: true,
  folder_replaced: true,
  folder_unreadable: true,
  trust_not_saved: true,
  configuration_unlisted: true,
  configuration_item_too_long: true,
  adapter_message: true,
  pairing_request_closed: true,
  unknown_revision: true,
  change_unavailable: true,
};

function shown(texts: Texts, error: ServiceError): HTMLElement {
  const element = document.createElement("p");
  element.append(...errorWords(document, texts, error));
  return element;
}
/** An error with a code the protocol of this page does not have. */
const strange = (code: string): ServiceError =>
  ({ code, message: "In English" }) as unknown as ServiceError;

describe("the words of an error", () => {
  it("LANG-12: every code has a text of the page", () => {
    for (const code of Object.keys(CODES) as (keyof typeof CODES)[]) {
      const said = shown(bracketedTexts(), { code, itemKind: "hook", message: "" });
      expect(said.textContent, code).toMatch(/^⟦[^⟦⟧]+⟧$/);
    }
    expect(
      shown(textsOf("ru"), { code: "agent_failed", message: "The agent could not answer" })
        .textContent,
    ).toBe("Агент не смог ответить.");
  });

  it("LANG-12: an error without a code or with an unknown one shows its message", () => {
    const russian = textsOf("ru");
    expect(shown(russian, { message: "In English" }).textContent).toBe("In English");
    for (const code of ["of_a_newer_service", "constructor", "toString", "__proto__"]) {
      expect(shown(russian, strange(code)).textContent).toBe("In English");
    }
    // Without a kind it can name, too.
    expect(shown(russian, strange("configuration_item_too_long")).textContent).toBe("In English");
  });

  it("LANG-12: names the kind of the item that is too long", () => {
    const error = { code: "configuration_item_too_long", message: "" } as const;
    expect(shown(textsOf("en"), { ...error, itemKind: "mcp_server" }).textContent).toBe(
      "An MCP server in the configuration has a path or a name too long to show.",
    );
  });

  it("LANG-13, UI-11: what the adapter reports is an element of its own, as text with marks", () => {
    const message = "<b>FAKE.md</b> \u202e {file} cannot be read";
    const said = shown(textsOf("ru"), { code: "adapter_message", message });
    expect(said.firstChild?.textContent).toBe("Адаптер сообщает:");
    const reported = said.querySelector('[data-role="adapter-message"]');
    expect(reported?.textContent).toBe("<b>FAKE.md</b> ⟨RLO⟩ {file} cannot be read");
    expect(said.querySelector("b")).toBeNull();
  });
});
