import { expect, it, vi } from "vitest";
import { textsOf } from "@crawdad/shared";
import { PinnedQuestion, questionIndex } from "./pinned-question";

function entries(...kinds: string[]): HTMLCollection {
  const list = document.createElement("ol");
  for (const [i, kind] of kinds.entries()) {
    const item = document.createElement("li");
    item.dataset["kind"] = kind;
    item.getBoundingClientRect = () => new DOMRect(0, i * 100, 300, 90);
    list.append(item);
  }
  return list.children;
}

it("UI-56: waits for the entire question to leave and removes it at the end of the answer", () => {
  const items = entries("user", "agent", "user", "agent");
  expect(questionIndex(items, 89, 500)).toBeUndefined();
  expect(questionIndex(items, 90, 100)).toBeUndefined();
  expect(questionIndex(items, 90, 101)).toBe(0);
  expect(questionIndex(items, 189, 500)).toBe(0);
  expect(questionIndex(items, 190, 500)).toBeUndefined();
  expect(questionIndex(items, 300, 500)).toBe(2);
  expect(questionIndex(items, 390, 500)).toBeUndefined();
});
it("UI-56: an answer before the first loaded question has no target", () => {
  expect(questionIndex(entries("agent", "user", "agent"), 10, 400)).toBeUndefined();
  expect(questionIndex(entries(), 10, 400)).toBeUndefined();
});
it("UI-56: notices and errors are not answers or questions", () => {
  const items = entries("user", "notice", "error", "agent");
  expect(questionIndex(items, 130, 280)).toBeUndefined();
  expect(questionIndex(items, 130, 310)).toBe(0);
  expect(questionIndex(items, 301, 410)).toBe(0);
});

function preview(text: string, version = "1.0") {
  const pin = new PinnedQuestion(document, textsOf("en"));
  const original = document.createElement("li");
  original.scrollIntoView = vi.fn();
  const label = pin.bar.querySelector("span") as HTMLElement;
  const expand = pin.bar.querySelector('[data-role="expand-question"]') as HTMLButtonElement;
  let height = 40;
  Object.defineProperties(label, {
    clientHeight: { value: 40 },
    scrollHeight: { get: () => height },
  });
  pin.show(original, text, version);
  return {
    pin,
    original,
    label,
    expand,
    resize: (n: number) => {
      height = n;
      pin.measure();
    },
  };
}

it("UI-57: keeps words, nested lists, links and code, without Markdown controls", () => {
  const { label } = preview(
    "# **Title**\n\n> - *test* and `code`\n\n[docs](https://example.org/)\n\n```\nx < y\n```",
  );
  expect(label.textContent).toBe("Title\ntest and code\ndocs (https://example.org/)\nx < y");
  expect(label.children).toHaveLength(0);
  expect(preview("**raw**", "unknown").label.textContent).toBe("**raw**");
});

it("PIC-7, UI-57: a message with pictures alone is called Picture", () => {
  const { label } = preview("");
  expect(label.textContent).toBe("Picture");
  expect(label.lang).toBe("en");
  expect(preview("words").label.lang).toBe("");
});

it("UI-57: only overflow without the button needs Expand, also after a resize", () => {
  const { expand, resize } = preview("words");
  expect(expand.hidden).toBe(true);
  resize(41);
  expect(expand.hidden).toBe(false);
  expect(expand.textContent).toBe("Expand");
  resize(40);
  expect(expand.hidden).toBe(true);
});

it("UI-58: Expand keeps the place, the text jumps to its original, and reset dismisses the window", () => {
  const { pin, original, label, expand, resize } = preview("**full** question");
  const dialog = pin.root.querySelector("dialog") as HTMLDialogElement;
  dialog.showModal = () => {
    dialog.open = true;
  };
  dialog.close = () => {
    dialog.open = false;
  };
  resize(70);
  expand.click();
  expect(dialog.open).toBe(true);
  expect(dialog.textContent).toContain("full question");
  expect(original.scrollIntoView).not.toHaveBeenCalled();
  dialog.querySelector("button")?.click();
  expect(dialog.open).toBe(false);
  label.click();
  expect(original.scrollIntoView).toHaveBeenCalledWith({ block: "start" });
  expand.click();
  pin.reset();
  expect(dialog.open).toBe(false);
  expect(pin.root.textContent).not.toContain("full question");
});
