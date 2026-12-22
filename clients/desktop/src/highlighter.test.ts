import { beforeEach, describe, expect, it } from "vitest";
import { CODE_LANGUAGES, PLAIN_TEXT, type CodeLanguage } from "@crawdad/shared";
import { BlockColours, HighlightQueue, TextWork } from "./highlighter";

/** A clock that stands still unless a test moves it. */
class FakeClock {
  time = 1000;
  private timers: Array<{ run: () => void; at: number }> = [];

  now(): number {
    return this.time;
  }
  later(run: () => void, ms: number): void {
    this.timers.push({ run, at: this.time + ms });
  }
  /** Runs the next task that is due; false when there is none. */
  step(): boolean {
    const index = this.timers.findIndex(({ at }) => at <= this.time);
    if (index < 0) return false;
    this.timers.splice(index, 1)[0]?.run();
    return true;
  }
  /** Runs all that is due until `ms` from now. */
  pass(ms: number): void {
    this.time += ms;
    while (this.step());
  }
}

const language = (title: string): CodeLanguage => {
  const found = CODE_LANGUAGES.find((one) => one.title === title);
  if (!found) throw new Error(title);
  return found;
};
const JAVA = language("Java");
const JSON_CODE = language("JSON");

let clock: FakeClock;
let queue: HighlightQueue;
let took: number;
/** The codes given to the highlighter, in order. */
let done: string[];

/** A block in a text of its own unless told otherwise. */
function block(work = new TextWork(), shown = () => true) {
  let changes = 0;
  const colours = new BlockColours(queue, work, shown, () => changes++);
  return { colours, changes: () => changes };
}
const texts = (colours: BlockColours): string[] => colours.pieces.map(({ text }) => text);

beforeEach(() => {
  clock = new FakeClock();
  took = 1;
  done = [];
  queue = new HighlightQueue(clock, (code, { title }) => {
    done.push(`${title} ${code}`);
    clock.time += took;
    return [{ text: code, kind: "keyword" }];
  });
});

describe("the colours of blocks", () => {
  it("UI-45: come after the text is shown, one block in a task", () => {
    const [first, second] = [block(), block()];
    first.colours.want("a", JAVA, false);
    second.colours.want("b", JAVA, false);
    expect(done).toEqual([]);
    expect(first.colours.pieces).toEqual([]);

    clock.step();
    expect(done).toEqual(["Java a"]);
    expect(first.colours.pieces).toEqual([{ text: "a", kind: "keyword" }]);
    expect([first.changes(), second.changes()]).toEqual([1, 0]);

    clock.step();
    expect(done).toEqual(["Java a", "Java b"]);
    expect(clock.step()).toBe(false);
  });

  it("UI-45: code without rules is never highlighted, and the same code only once", () => {
    const { colours } = block();
    colours.want("a", PLAIN_TEXT, false);
    clock.pass(1000);
    colours.want("a", JAVA, false);
    clock.pass(1000);
    colours.want("a", JAVA, false);
    clock.pass(1000);
    expect(done).toEqual(["Java a"]);
    colours.want("a", PLAIN_TEXT, false);
    expect(colours.pieces).toEqual([]);
  });

  it("UI-45: after 500 milliseconds of work on a text no new block of it is coloured", () => {
    took = 250;
    const work = new TextWork();
    const blocks = [block(work), block(work), block(work)];
    const other = block();
    blocks.forEach(({ colours }, index) => colours.want(String(index), JAVA, false));
    other.colours.want("other", JAVA, false);
    clock.pass(5000);
    expect(done).toEqual(["Java 0", "Java 1", "Java other"]);

    // What the owner chooses is applied all the same, and so is the end of a block that has its colours.
    blocks[2]?.colours.choose(JSON_CODE);
    blocks[0]?.colours.want("0+", JAVA, false);
    clock.pass(5000);
    expect(done.slice(3)).toEqual(["JSON 2", "Java 0+"]);
  });

  it("UI-45: a block that grows is coloured again after 250 milliseconds", () => {
    const { colours } = block();
    colours.want("a", JAVA, true);
    clock.pass(0);
    colours.want("ab", JAVA, true);
    colours.want("abc", JAVA, true);
    clock.pass(248);
    expect(done).toEqual(["Java a"]);
    // The part that was coloured keeps its colours, what came after it has none.
    expect(texts(colours)).toEqual(["a"]);
    clock.pass(2);
    expect(done).toEqual(["Java a", "Java abc"]);
  });

  it("UI-45: a block that grows waits ten times as long as the last time took", () => {
    took = 40;
    const { colours } = block();
    colours.want("a", JAVA, true);
    clock.pass(0);
    colours.want("ab", JAVA, true);
    clock.pass(399);
    expect(done).toHaveLength(1);
    clock.pass(1);
    expect(done).toHaveLength(2);
  });

  it("UI-45: the end of a block and a choice of the owner do not wait", () => {
    const { colours } = block();
    colours.want("a", JAVA, true);
    clock.pass(0);
    colours.want("ab", JAVA, true);
    colours.want("abc", JAVA, false);
    clock.pass(0);
    expect(done).toEqual(["Java a", "Java abc"]);

    const growing = block();
    growing.colours.want("x", JAVA, true);
    clock.pass(0);
    growing.colours.choose(JSON_CODE);
    clock.pass(0);
    expect(done.slice(2)).toEqual(["Java x", "JSON x"]);
  });

  it("UI-45: the choice of the owner comes before the blocks that wait", () => {
    const [first, second] = [block(), block()];
    first.colours.want("a", JAVA, false);
    second.colours.want("b", JAVA, false);
    second.colours.choose(JSON_CODE);
    clock.pass(0);
    expect(done).toEqual(["JSON b", "Java a"]);
  });

  it("UI-45: a block that left the page, as when the owner opens another chat, is not coloured", () => {
    let shown = true;
    const gone = block(undefined, () => shown);
    const here = block();
    gone.colours.want("gone", JAVA, false);
    here.colours.want("here", JAVA, false);
    shown = false;
    clock.step();
    expect(done).toEqual(["Java here"]);
    expect(clock.step()).toBe(false);
  });

  it("UI-45: code that became another keeps the colours of the beginning they share", () => {
    const { colours } = block();
    colours.want("a\n``", JAVA, true);
    clock.pass(0);
    colours.want("a", JAVA, true);
    expect(texts(colours)).toEqual(["a"]);
    colours.want("b", JAVA, true);
    expect(texts(colours)).toEqual([]);
  });

  it("UI-45: code the highlighter refuses stays plain, and is not tried again", () => {
    let tries = 0;
    queue = new HighlightQueue(clock, () => {
      tries++;
      return undefined;
    });
    const { colours } = block();
    colours.want("a", JAVA, false);
    clock.pass(0);
    colours.want("a", JAVA, false);
    clock.pass(1000);
    expect(colours.pieces).toEqual([]);
    expect(tries).toBe(1);
  });
});
