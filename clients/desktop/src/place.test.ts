import { afterEach, describe, expect, it } from "vitest";
import { align, place, same, setText } from "./place";

/** What a change of the page took off it and put on it, by the text of the nodes. */
function changesOf(target: Node, change: () => void): { added: string[]; removed: string[] } {
  const observer = new MutationObserver(() => {});
  observer.observe(target, { childList: true, subtree: true });
  change();
  const records = observer.takeRecords();
  observer.disconnect();
  const texts = (nodes: NodeList[]): string[] =>
    nodes.flatMap((list) => [...list].map((node) => node.textContent ?? ""));
  return {
    added: texts(records.map((record) => record.addedNodes)),
    removed: texts(records.map((record) => record.removedNodes)),
  };
}

const item = (text: string): HTMLElement => {
  const element = document.createElement("li");
  element.textContent = text;
  return element;
};

afterEach(() => document.body.replaceChildren());

describe("place", () => {
  const [a, b, c, d] = [item("a"), item("b"), item("c"), item("d")];

  for (const [name, before, after, added, removed] of [
    ["the same nodes", [a, b], [a, b], [], []],
    ["a node at the end", [a, b], [a, b, c], ["c"], []],
    ["nodes at the start", [c], [a, b, c], ["a", "b"], []],
    ["a node in the middle", [a, c], [a, b, c], ["b"], []],
    ["a node that went", [a, b, c], [a, c], [], ["b"]],
    ["a node in place of another", [a, b, d], [a, c, d], ["c"], ["b"]],
    ["nothing", [a, b], [], [], ["a", "b"]],
  ] as const) {
    it(`UI-49: ${name}: only what changed leaves the page or comes to it`, () => {
      const list = document.createElement("ol");
      list.append(...before);
      const changes = changesOf(list, () => place(list, after));
      expect([...list.childNodes]).toEqual(after);
      expect(changes).toEqual({ added, removed });
    });
  }

  it("puts nodes into a new order", () => {
    const list = document.createElement("ol");
    list.append(a, b, c);
    place(list, [c, a, b]);
    expect(list.textContent).toBe("cab");
  });
});

describe("align", () => {
  for (const [name, before, after, was] of [
    ["added at the end", "ab", "abc", [0, 1, undefined]],
    ["added at the start", "bc", "abc", [undefined, 0, 1]],
    ["added on both sides", "bc", "abcd", [undefined, 0, 1, undefined]],
    ["one replaced", "abc", "axc", [0, undefined, 2]],
    ["an equal one added at the start", "ab", "aab", [undefined, 0, 1]],
    ["an equal one added at the end", "ab", "aba", [0, 1, undefined]],
    [
      "equal ones that cannot be told apart",
      "xaby",
      "zaabw",
      [undefined, undefined, undefined, 2, undefined],
    ],
    ["all others", "ab", "cd", [undefined, undefined]],
    ["none before", "", "a", [undefined]],
    ["none after", "a", "", []],
  ] as const) {
    it(`UI-49: ${name}`, () => {
      expect(align([...before], [...after])).toEqual(was);
    });
  }
});

describe("same", () => {
  it("compares plain data as deep as it goes", () => {
    const block = () => ({ kind: "list", items: [[{ kind: "code", text: "a" }], []] });
    expect(same(block(), block())).toBe(true);
    expect(same({ a: undefined }, { b: undefined })).toBe(false);
    expect(same({ a: 1 }, { a: 1, b: 2 })).toBe(false);
    expect(same([1], [1, 2])).toBe(false);
    expect(same([], {})).toBe(false);
    expect(same(null, {})).toBe(false);
    expect(same("1", 1)).toBe(false);
  });
});

describe("setText", () => {
  it("UI-49: text that grew keeps what is selected in it", () => {
    const node = document.createTextNode("one two");
    document.body.append(node);
    getSelection()?.setBaseAndExtent(node, 4, node, 7);

    setText(node, "one two three");
    expect(node.data).toBe("one two three");
    expect(getSelection()?.toString()).toBe("two");

    setText(node, "other");
    expect(node.data).toBe("other");
  });

  it("does not touch a node that has the text already", () => {
    const node = document.createTextNode("one");
    const observer = new MutationObserver(() => {});
    observer.observe(node, { characterData: true });
    setText(node, "one");
    expect(observer.takeRecords()).toHaveLength(0);
  });
});
