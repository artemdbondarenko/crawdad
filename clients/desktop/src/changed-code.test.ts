import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { textsOf } from "@crawdad/shared";
import { ChangedCode, type ChangedLine } from "./changed-code";

let tasks: Array<() => void>;
let code: ChangedCode;

beforeEach(() => {
  tasks = [];
  code = new ChangedCode(document, textsOf("en", "en-US"), (run) => tasks.push(run));
  document.body.replaceChildren(code.element);
});

/** Does everything that was put off; returns how many times the page had a turn. */
function finish(): number {
  let turns = 0;
  for (let run = tasks.shift(); run; run = tasks.shift()) {
    run();
    turns++;
  }
  return turns;
}

/** Lines from a short form, such as `+added`. */
const lines = (...short: string[]): ChangedLine[] =>
  short.map((line) => ({
    change: line.startsWith("+") ? "added" : line.startsWith("-") ? "removed" : "same",
    text: line.slice(1),
  }));
const same = (count: number): string[] => Array.from({ length: count }, (_, i) => ` ${i}`);

const all = (role: string): HTMLElement[] => [
  ...code.element.querySelectorAll<HTMLElement>(`[data-role="${role}"]`),
];
/** What the page shows, in order: a line as `change number`, a button as its words. */
const shown = (): string[] =>
  [...code.element.querySelectorAll<HTMLElement>("[data-line], button")].map((element) =>
    element.dataset["line"]
      ? `${element.dataset["change"]} ${element.dataset["line"]}`
      : element.textContent,
  );

describe("ChangedCode", () => {
  it("VIEW-4: numbers new lines by the new file and removed ones by the old, outside the text", () => {
    code.show(lines(" a", "-b", "-c", "+d", " e"));
    expect(shown()).toEqual(["same 1", "removed 2", "removed 3", "added 2", "same 3"]);
    expect(all("change-line").map((line) => line.lastChild?.textContent)).toEqual(
      Array(5).fill("\n"),
    );
    all("change-says").forEach((words) => words.remove());
    expect(code.element.textContent).toBe("a\nb\nc\nd\ne\n");
  });

  it("VIEW-4: tells a screen reader where the kind of the lines changes", () => {
    code.show(lines(" a", "-b", "-c", "+d", " e"));
    expect(all("change-line").map((line) => line.firstChild?.textContent)).toEqual([
      "a",
      "Removed:",
      "c",
      "Added:",
      "Unchanged:",
    ]);
  });

  it("VIEW-4: shows invisible characters as marks and text from outside as text", () => {
    code.show(lines("+<b>x</b>\u202e"));
    expect(code.element.querySelector("b")).toBeNull();
    expect(all("invisible").map((element) => element.textContent)).toEqual(["⟨RLO⟩"]);
  });

  it("VIEW-4: folds more than ten unchanged lines but for three next to a change", () => {
    code.show(lines(...same(10), "+x", ...same(11), "+y", ...same(12)));
    const numbers = (from: number, to: number): string[] =>
      Array.from({ length: to - from + 1 }, (_, i) => `same ${from + i}`);
    expect(shown()).toEqual([
      ...numbers(1, 10),
      "added 11",
      ...numbers(12, 14),
      "Show 5 unchanged lines",
      ...numbers(20, 22),
      "added 23",
      ...numbers(24, 26),
      "Show 9 unchanged lines",
    ]);
  });

  it("VIEW-4: shows folded lines in their place and moves the focus to them", () => {
    code.show(lines(...same(12), "+x"));
    const [button] = all("change-more");
    button?.focus();
    button?.click();
    expect(all("change-more")).toEqual([]);
    expect(shown()).toHaveLength(13);
    expect(shown()[0]).toBe("same 1");
    expect(document.activeElement).toBe(all("change-line")[0]);
  });

  it("VIEW-4: a press on the button does not wait for the rest of long code", () => {
    code.show(lines(...same(12), ...Array.from({ length: 5_000 }, () => "+x")));
    all("change-more")[0]?.click();
    expect(shown().slice(0, 2)).toEqual(["same 1", "same 2"]);
    finish();
    expect(all("change-line")).toHaveLength(5_012);
  });

  it("VIEW-4: brings long code in parts, whole in the end", () => {
    const many = Array.from({ length: 20_000 }, (_, i) => `+line ${i}`);
    code.show(lines(...many));
    const first = all("change-line").length;
    expect(first).toBeGreaterThan(100);
    expect(first).toBeLessThan(1_000);
    expect(finish()).toBeGreaterThan(20);
    expect(all("change-line")).toHaveLength(20_000);
    expect(all("change-line").at(-1)?.textContent).toBe("line 19999\n");
  });

  it("VIEW-4: brings one long line in parts too", () => {
    code.show(lines(`+${"a\u200b".repeat(5_000)}`));
    expect(all("invisible").length).toBeLessThan(2_000);
    finish();
    expect(all("invisible")).toHaveLength(5_000);
    expect(all("change-line")).toHaveLength(1);
  });

  it("VIEW-4: needs no turn of its own for every small stretch", () => {
    code.show(lines(...Array.from({ length: 200 }, () => ["+x", ...same(12)]).flat()));
    expect(finish()).toBeLessThan(10);
    expect(all("change-more")).toHaveLength(200);
  });

  it("VIEW-4: another file replaces one that is not whole yet, its first part at once", () => {
    code.show(lines(...Array.from({ length: 5_000 }, () => "+old")));
    code.show(lines("+new"));
    expect(shown()).toEqual(["added 1"]);
    finish();
    expect(code.element.textContent).toBe("Added:new\n");
  });

  it("VIEW-4: colours the lines there are, and those that are shown later", () => {
    code.show(lines(...same(12), "-old", "+new"));
    const pieces = (text: string) => [{ kind: "keyword" as const, text }];
    code.colour({
      now: [...same(12).map((line) => pieces(line.slice(1))), pieces("new")],
      before: [...same(12).map(() => []), [{ kind: "string", text: "old" }]],
    });
    finish();
    const tokens = (): Array<string | null> =>
      [...code.element.querySelectorAll("[data-token=keyword]")].map((token) => token.textContent);
    expect(tokens()).toEqual(["9", "10", "11", "new"]);
    expect(code.element.querySelector("[data-token=string]")?.textContent).toBe("old");
    expect(all("change-says").map((words) => words.textContent)).toEqual(["Removed:", "Added:"]);
    all("change-more")[0]?.click();
    expect(tokens().slice(0, 2)).toEqual(["0", "1"]);
  });
});

describe("ChangedCode with another content of the same file", () => {
  const ROW = 20;
  const texts = (from: number, to: number, sign = "+"): string[] =>
    Array.from({ length: to - from }, (_, i) => `${sign}line ${from + i}`);

  // jsdom lays nothing out: here every line and every button is one row.
  beforeEach(() => {
    let drawn: Element | null = null;
    let places = new Map<Element, number>();
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (
      this: HTMLElement,
    ) {
      // Counted once for a content: long code asks for every line.
      if (drawn !== code.element.firstElementChild || !places.has(this)) {
        drawn = code.element.firstElementChild;
        const rows = code.element.querySelectorAll("[data-line], button");
        places = new Map([...rows].map((row, at) => [row, at]));
        places.set(code.element, 0);
      }
      const top =
        this === code.element ? 0 : (places.get(this) ?? -1) * ROW - code.element.scrollTop;
      return { top, bottom: top + ROW } as DOMRect;
    });
  });
  afterEach(() => vi.restoreAllMocks());

  /** The first line in sight and where it is. */
  const inSight = (): string => {
    const line = all("change-line").find((one) => one.getBoundingClientRect().bottom > 0);
    const words = line?.lastChild?.previousSibling?.textContent ?? "";
    return `${words} at ${line?.getBoundingClientRect().top}`;
  };

  it("S-CHG-5, VIEW-7: the line the owner reads stays where it is when lines come above", () => {
    code.show(lines(...texts(0, 100)));
    code.element.scrollTop = 1_005;
    expect(inSight()).toBe("line 50 at -5");
    expect(code.update(lines(...texts(200, 220), ...texts(0, 100)))).toBe(true);
    expect(inSight()).toBe("line 50 at -5");
    code.update(lines(...texts(30, 100), ...texts(300, 340)));
    expect(inSight()).toBe("line 50 at -5");
  });

  it("VIEW-7: when that line is gone, the nearest one that is still there keeps its place", () => {
    code.show(lines(...texts(0, 100)));
    code.element.scrollTop = 1_000;
    code.update(lines(...texts(200, 210), ...texts(0, 49), ...texts(53, 100)));
    // Line 48 was the nearest, two rows above the first one in sight.
    expect(inSight()).toBe("line 54 at 0");
    expect(code.element.scrollTop).toBe(60 * ROW);
  });

  it("VIEW-7: of two lines as near, the one below keeps its place", () => {
    code.show(lines(...texts(0, 100)));
    code.element.scrollTop = 1_000;
    code.update(lines(...texts(0, 49), ...texts(200, 210), ...texts(52, 100)));
    expect(all("change-line")[59]?.textContent).toBe("line 52\n");
    expect(code.element.scrollTop).toBe(57 * ROW);
  });

  it("VIEW-7: a content with nothing of the one before starts where it was scrolled to", () => {
    code.show(lines(...texts(0, 100)));
    code.element.scrollTop = 400;
    code.update(lines(...texts(200, 300)));
    expect(code.element.scrollTop).toBe(400);
  });

  it("VIEW-7: the parts the owner unfolded stay unfolded, the others stay folded", () => {
    const [first, second] = [texts(0, 30, " "), texts(50, 80, " ")];
    code.show(lines(...first, "+x", ...second));
    all("change-more")[1]?.click();
    code.update(lines(...first, "+x", "+y", ...second));
    expect(all("change-more").map((more) => more.textContent)).toEqual(["Show 27 unchanged lines"]);
    // Also in the content after that one.
    code.update(lines("+w", ...first, "+x", ...second));
    expect(all("change-more")).toHaveLength(1);
    expect(shown().at(-1)).toBe("same 62");
  });

  it("VIEW-7: the same content again touches nothing", () => {
    code.show(lines(...texts(0, 3)));
    const [line] = all("change-line");
    expect(code.update(lines(...texts(0, 3)))).toBe(false);
    expect(code.update(lines(...texts(0, 2), "-line 2"))).toBe(true);
    expect(all("change-line")[0]).not.toBe(line);
    expect(shown()).toEqual(["added 1", "added 2", "removed 1"]);
  });

  it("VIEW-7: long code stays as it was until the new one is whole, and the last of several wins", () => {
    code.show(lines(...texts(0, 5_000)));
    finish();
    code.element.scrollTop = 4_000 * ROW;
    code.update(lines("+new", ...texts(0, 5_000)));
    expect(all("change-line")).toHaveLength(5_000);
    expect(inSight()).toBe("line 4000 at 0");
    code.update(lines("+newer", "+x", ...texts(0, 5_000)));
    expect(code.update(lines("+newer", "+x", ...texts(0, 5_000)))).toBe(false);
    finish();
    expect(all("change-line")).toHaveLength(5_002);
    expect(all("change-line")[0]?.textContent).toBe("Added:newer\n");
    expect(inSight()).toBe("line 4000 at 0");
  });

  it("VIEW-4, VIEW-7: colours are for the content that came last, and another file ends what is under way", () => {
    code.show(lines(...texts(0, 2_000)));
    finish();
    code.update(lines("+new", ...texts(0, 2_000)));
    code.colour({ now: [[{ kind: "keyword", text: "new" }]] });
    expect(code.element.querySelector("[data-token]")).toBeNull();
    finish();
    expect(code.element.querySelector("[data-token]")?.textContent).toBe("new");

    code.update(lines("+newer", ...texts(0, 2_000)));
    code.show(lines("+other"));
    finish();
    expect(code.element.textContent).toBe("Added:other\n");
  });

  it("VIEW-7: the lines that stay have their colours at once, and new colours take their place", () => {
    const colours = (kind: "keyword" | "string", ...words: string[]) => ({
      now: words.map((text) => [{ kind, text }]),
    });
    const tokens = (): string[] =>
      [...code.element.querySelectorAll<HTMLElement>("[data-token]")].map(
        (token) => `${token.dataset["token"]} ${token.textContent}`,
      );
    code.show(lines("+a", "+b"));
    code.colour(colours("keyword", "a", "b"));
    code.update(lines("+c", "+a", "+b"));
    expect(tokens()).toEqual(["keyword a", "keyword b"]);
    const [, , last] = all("change-line");
    const word = last?.firstElementChild;
    code.colour({
      now: [[{ kind: "string", text: "c" }], [{ text: "a" }], [{ kind: "keyword", text: "b" }]],
    });
    expect(tokens()).toEqual(["string c", "keyword b"]);
    // What has its colours already is left alone, with what the owner has selected in it.
    expect(last?.firstElementChild).toBe(word);
  });

  it("VIEW-2, VIEW-7: the focus stays in the code, and never comes to it from elsewhere", () => {
    code.show(lines(...texts(0, 20, " "), "+x"));
    all("change-more")[0]?.focus();
    code.update(lines(...texts(0, 20, " "), "+y"));
    expect(document.activeElement).toBe(code.element);
    const field = document.createElement("textarea");
    document.body.append(field);
    field.focus();
    code.update(lines(...texts(0, 20, " "), "+z"));
    expect(document.activeElement).toBe(field);
  });

  it("VIEW-7: another file starts at its beginning, with everything folded", () => {
    code.update(lines(...texts(0, 30, " "), "+x"));
    all("change-more")[0]?.click();
    code.element.scrollTop = 100;
    code.show(lines(...texts(0, 30, " "), "+x"));
    expect(code.element.scrollTop).toBe(0);
    expect(all("change-more")).toHaveLength(1);
  });
});
