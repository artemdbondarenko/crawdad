import { beforeEach, describe, expect, it } from "vitest";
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
