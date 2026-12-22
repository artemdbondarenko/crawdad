import { beforeEach, describe, expect, it, vi } from "vitest";
import { DictatedText } from "./dictated-text";

let field: HTMLTextAreaElement;
let changed: ReturnType<typeof vi.fn<() => void>>;
let dictated: DictatedText;

beforeEach(() => {
  field = document.createElement("textarea");
  changed = vi.fn();
  dictated = new DictatedText(field, changed);
  document.body.replaceChildren(dictated.layer, field);
});

/** Fills the field; `|` is the cursor, two of them are the ends of the selection. */
function type(text: string): void {
  const [before = "", selected = "", after] = text.split("|");
  field.value = before + selected + (after ?? "");
  field.setSelectionRange(
    before.length,
    after === undefined ? before.length : (before + selected).length,
  );
}

/** What the owner sees: the text, dictated parts in brackets. */
function seen(): string {
  return [...dictated.layer.childNodes]
    .map((node) => (node.nodeName === "MARK" ? `[${node.textContent}]` : node.textContent))
    .join("")
    .replace("\u200b", "");
}

const edit = (value: string): void => {
  field.value = value;
  field.dispatchEvent(new Event("input"));
};

describe("dictated text", () => {
  it.each([
    ["an empty field", "|", "[New text.]"],
    ["after a sentence", "First run.|", "First run. [New text.]"],
    ["after a space or a line", "Do: |", "Do: [New text.]"],
    ["between words", "one| two", "one [New text.] two"],
    ["inside a word", "wo|rd", "wo [New text.] rd"],
    ["at the beginning", "|word", "[New text.] word"],
    ["before a sign", "word|, more", "word [New text.], more"],
    ["inside brackets", "(|)", "([New text.])"],
    ["inside quotes", "\u00ab|\u00bb", "\u00ab[New text.]\u00bb"],
    ["after the selection", "keep |this| too", "keep this [New text.] too"],
  ])("VOICE-10: goes in at the cursor and removes nothing: %s", (_, typed, result) => {
    // One mark of the cursor in the middle splits the text in two, not in three.
    if (typed.split("|").length === 2) {
      const at = typed.indexOf("|");
      field.value = typed.replace("|", "");
      field.setSelectionRange(at, at);
    } else type(typed);

    dictated.insert("New text.");

    expect(seen()).toBe(result);
    expect(field.value).toBe(result.replace(/[[\]]/g, ""));
  });

  it("VOICE-10, VOICE-12: the cursor is after the text, and nothing is selected", () => {
    field.value = "one two";
    field.setSelectionRange(3, 3);
    dictated.insert("New.");

    expect(field.selectionStart).toBe("one New.".length);
    expect(field.selectionEnd).toBe(field.selectionStart);
  });

  it("VOICE-10: works while the field is disabled", () => {
    field.value = "typed";
    field.disabled = true;
    dictated.insert("New.");

    expect(field.value).toBe("typed New.");
    expect(dictated.marked).toBe(true);
  });

  it("VOICE-12: what was dictated before stays marked, also around a new text", () => {
    dictated.insert("One.");
    dictated.insert("Two.");
    expect(seen()).toBe("[One.] [Two.]");

    field.setSelectionRange(0, 0);
    dictated.insert("Zero.");
    expect(seen()).toBe("[Zero.] [One.] [Two.]");

    field.setSelectionRange("Zero. On".length, "Zero. On".length);
    dictated.insert("Half.");
    expect(seen()).toBe("[Zero.] [On] [Half.] [e.] [Two.]");
  });

  it("VOICE-12: a change of the text takes the marks away, the cursor does not", () => {
    dictated.insert("New.");
    expect(dictated.layer.hidden).toBe(false);
    expect(changed).toHaveBeenCalledTimes(1);
    field.setSelectionRange(0, 0);
    field.dispatchEvent(new Event("select"));
    expect(dictated.marked).toBe(true);

    edit("New!");

    expect(dictated.marked).toBe(false);
    expect(dictated.layer.hidden).toBe(true);
    expect(dictated.layer.childNodes).toHaveLength(0);
    expect(changed).toHaveBeenCalledTimes(2);
    edit("New!!");
    expect(changed).toHaveBeenCalledTimes(2);
  });

  it("VOICE-12: a text that comes back above keeps the marks where they are", () => {
    dictated.prepend("sent before");
    expect(field.value).toBe("sent before");
    dictated.insert("New.");
    dictated.prepend("first");

    expect(seen()).toBe("first\nsent before [New.]");
    expect(field.value).toBe("first\nsent before New.");
  });

  it("VOICE-12: the beginning is brought into sight, and the layer scrolls with the field", () => {
    vi.spyOn(HTMLElement.prototype, "offsetTop", "get").mockReturnValue(120);
    vi.spyOn(HTMLElement.prototype, "offsetHeight", "get").mockReturnValue(20);
    try {
      dictated.insert("New.");
      expect(field.scrollTop).toBe(110);
      expect(dictated.layer.scrollTop).toBe(110);

      field.scrollTop = 30;
      field.dispatchEvent(new Event("scroll"));
      expect(dictated.layer.scrollTop).toBe(30);
    } finally {
      vi.restoreAllMocks();
    }
  });

  it("UI-11: is text only, and a screen reader does not read it twice", () => {
    dictated.insert("<b>bold</b>");

    expect(dictated.layer.querySelector("b")).toBeNull();
    expect(dictated.layer.getAttribute("aria-hidden")).toBe("true");
  });
});
