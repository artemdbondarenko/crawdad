import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { parseAnswer, textsOf, type Texts } from "@crawdad/shared";
import { browserTools, linesOf, type CodeTools, type TextEnd } from "./code-block";
import { HighlightQueue } from "./highlighter";
import { ShownBlocks } from "./markdown";
import { TextPictures } from "./widgets/picture-view";

/** Plays the browser: records what is copied, refuses when told to, and runs timers when told to. */
class FakeTools implements CodeTools {
  texts: Texts = textsOf("en", "en-US");
  readonly copied: string[] = [];
  refuses = false;
  hovering = true;
  readonly highlights = new HighlightQueue({ now: () => 0, later: (run) => this.tasks.push(run) });
  /** What the highlighter does later. */
  tasks: Array<() => void> = [];
  timers: Array<{ run: () => void; ms: number }> = [];

  copy(text: string): Promise<void> {
    this.copied.push(text);
    return this.refuses ? Promise.reject(new Error("denied")) : Promise.resolve();
  }
  hovers(): boolean {
    return this.hovering;
  }
  later(run: () => void, ms: number): void {
    this.timers.push({ run, ms });
  }
  readonly folds: Array<[Element, boolean]> = [];
  folded(block: HTMLElement, folded: boolean): void {
    this.folds.push([block, folded]);
  }
  runTimer(): number | undefined {
    const timer = this.timers.shift();
    timer?.run();
    return timer?.ms;
  }
}

let tools: FakeTools;
const pictures = new TextPictures(document, textsOf("en"), () => {});
let box: HTMLElement;
let blocks: ShownBlocks;

function show(text: string, end: TextEnd = "whole"): void {
  blocks.update(parseAnswer(text, "1.0") ?? [], end);
  box.replaceChildren(...blocks.nodes);
}

const all = (role: string): HTMLElement[] => [
  ...box.querySelectorAll<HTMLElement>(`[data-role="${role}"]`),
];
const one = (role: string): HTMLElement => {
  const [found, second] = all(role);
  if (!found || second) throw new Error(`not one ${role}`);
  return found;
};
const copy = (): HTMLButtonElement => one("code-copy") as HTMLButtonElement;
/** The words of the button, without its sign. */
const words = (): string | undefined => copy().firstChild?.textContent ?? undefined;
const settled = () => new Promise((resolve) => setTimeout(resolve, 0));
const press = (): Promise<unknown> => {
  copy().click();
  return settled();
};
const code = (): string | null | undefined => box.querySelector("pre > code")?.textContent;

beforeEach(() => {
  tools = new FakeTools();
  blocks = new ShownBlocks(document, tools, pictures);
  box = document.createElement("div");
  document.body.replaceChildren(box);
});
afterEach(() => document.body.replaceChildren());

describe("linesOf", () => {
  for (const [text, lines, blank] of [
    ["", [], []],
    ["\n", [], [""]],
    ["\n\n", [], ["", ""]],
    ["a", ["a"], []],
    ["a\n\n", ["a"], [""]],
    ["a\n\nb", ["a", "", "b"], []],
    ["a\n \t\n\n", ["a"], [" \t", ""]],
    ["  ", [], ["  "]],
    ["a\n\u00a0", ["a", "\u00a0"], []],
  ] as const) {
    it(`UI-47: ${JSON.stringify(text)}`, () => {
      expect(linesOf(text)).toEqual({ lines, blank });
    });
  }
});

describe("a block of code", () => {
  it("UI-43: is an area with a header and the code, in an answer, a quote and a list", () => {
    show("a\n\n```\nb\n```\n\n> ```\n> c\n> ```\n\n- ```\n  d\n  ```\n");
    expect(all("code-block")).toHaveLength(3);
    for (const block of all("code-block")) {
      expect([...block.children].map((child) => child.getAttribute("data-role"))).toEqual([
        "code-header",
        null,
        "code-end",
      ]);
      expect(block.querySelector(":scope > pre > code")).not.toBeNull();
    }
  });

  it("STYLE-5: its elements have no class and no style", () => {
    show("```\na\u200b\n\n```\n");
    for (const element of box.querySelectorAll("*")) {
      expect(element.hasAttribute("class") || element.hasAttribute("style")).toBe(false);
    }
  });

  it("UI-43: after the 200th block of a text, code has no header but still its marks", () => {
    const block = "```\na\u200b\n\n```\n\n";
    show(
      `${block.repeat(150)}> ${block.trimEnd().replaceAll("\n", "\n> ")}\n\n${block.repeat(51)}`,
    );
    expect(all("code-block")).toHaveLength(200);
    const bare = [...box.querySelectorAll("div > pre:not([data-role] > pre)")];
    expect(bare).toHaveLength(2);
    expect(bare[0]?.outerHTML).toBe(
      '<pre><code>a<span data-role="invisible">⟨U+200B⟩</span>\n\n</code></pre>',
    );
  });
});

describe("Copy", () => {
  for (const [text, end, says] of [
    ["```\na\nb\n```\n", "whole", "Copy 2 lines"],
    ["```\na\n\n\n```\n", "whole", "Copy 1 line"],
    ["```\n```\n", "whole", "Copy 0 lines"],
    ["```\n\n```\n", "whole", "Copy 0 lines"],
    ["```\na\nb\n```\n", "growing", "Copy 2 lines"],
    ["```\na\n\nb\n```\nc", "growing", "Copy 3 lines"],
    // An answer that is whole ends the block, also without a closing fence.
    ["```\na\nb", "whole", "Copy 2 lines"],
    ["```\na\nb", "cut", "Copy 2 lines of incomplete code"],
    ["```\na", "cut", "Copy 1 line of incomplete code"],
    // The answer was cut off after the block, not inside it.
    ["```\na\n```", "cut", "Copy 1 line"],
    ["> ```\n> a\n\nb", "cut", "Copy 1 line"],
  ] as const) {
    it(`UI-47: ${JSON.stringify(text)} of a text that is ${end}: ${says}`, () => {
      show(text, end);
      expect(words()).toBe(says);
      expect(copy().disabled).toBe(false);
    });
  }

  for (const text of ["```\na\nb", "```\na\nb\n```", "> ```\n> a"]) {
    it(`UI-47, UI-49: ${JSON.stringify(text)} may still grow, so nothing can be copied`, async () => {
      show(text, "growing");
      expect(words()).toBe("Copy");
      expect(copy().disabled).toBe(true);
      await press();
      expect(tools.copied).toEqual([]);
    });
  }

  it("UI-47: copies the code as it was written, without the word, control characters and blank lines at the end", async () => {
    show("```java\n\tif (a)\u200b {\n\n  \u001b[1mb  \n}\n \t\n\n```\n");
    await press();
    expect(tools.copied).toEqual(["\tif (a)\u200b {\n\n  [1mb  \n}"]);
  });

  it("UI-47: the blank lines at the end are a mark once the block has ended", () => {
    show("```\na\n\n\n", "growing");
    expect(code()).toBe("a\n\n");
    expect(one("code-end").hidden).toBe(true);

    show("```\na\n\n\n```\n", "growing");
    expect(code()).toBe("a");
    expect(one("code-end").hidden).toBe(false);
    expect(one("code-end").textContent).toBe("⏎ ×2");
  });

  it("UI-47: says for two seconds that the code is copied", async () => {
    show("```\na\nb\n```\n");
    await press();
    expect(words()).toBe("Copied");
    expect(copy().dataset["copied"]).toBe("yes");

    expect(tools.runTimer()).toBe(2000);
    expect(words()).toBe("Copy 2 lines");
    expect(copy().dataset["copied"]).toBeUndefined();
  });

  it("UI-47: says when the clipboard refused", async () => {
    tools.refuses = true;
    show("```\na\u200b\n```\n");
    await press();
    expect(words()).toBe("Not copied");
    expect(copy().dataset["copied"]).toBe("no");
    tools.runTimer();
    expect(words()).toBe("Copy 1 line");
  });

  it("UI-47: a second press starts the two seconds anew", async () => {
    show("```\na\n```\n");
    await press();
    await press();
    tools.runTimer();
    expect(words()).toBe("Copied");
    tools.runTimer();
    expect(words()).toBe("Copy 1 line");
  });

  it("UI-47: what it says of a press stays while the rest of the answer grows", async () => {
    show("```\na\n```\nb", "growing");
    await press();
    show("```\na\n```\nb c", "whole");
    expect(words()).toBe("Copied");
    tools.runTimer();
    expect(words()).toBe("Copy 1 line");
  });

  it("UI-46, UI-47: without a pointer that hovers it says after the press how many are invisible", async () => {
    tools.hovering = false;
    show("```\na\u200b\u200b\u001b\n```\n\n");
    await press();
    expect(words()).toBe("Copied, 3 invisible");

    show("```\na\u200b\u200b\u001b\n```\n\n```\nb\n```\n");
    all("code-copy")[1]?.click();
    await settled();
    expect(all("code-copy")[1]?.firstChild?.textContent).toBe("Copied");
  });
});

describe("the sign of invisible characters", () => {
  it("UI-46: is there only when the code has any, and is told to a screen reader", () => {
    show("```\na\n```\n");
    expect(one("code-warning").hidden).toBe(true);
    expect(copy().hasAttribute("aria-describedby")).toBe(false);

    show("```\na\n```\n\n```\nb\u200b\n```\n");
    const [first, second] = all("code-copy");
    const warning = second?.querySelector<HTMLElement>("[data-role=code-warning]");
    expect(second?.lastChild).toBe(warning);
    expect(warning?.hidden).toBe(false);
    expect(warning?.textContent).toBe("!");
    const described = document.getElementById(second?.getAttribute("aria-describedby") ?? "");
    expect(described).toBe(all("code-warning-text")[1]);
    expect(first?.hasAttribute("aria-describedby")).toBe(false);
  });

  for (const [text, says] of [
    [
      "a\u200b",
      "This code has 1 invisible character. It is shown in the code in a colour of its own.",
    ],
    [
      "a\u001b",
      "This code has 1 invisible character. It is shown in the code in a colour of its own. " +
        "It is a control character, which is not copied.",
    ],
    [
      "a\u200b\u200b\u001b",
      "This code has 3 invisible characters. They are shown in the code in a colour of their own. " +
        "1 of them is a control character, which is not copied.",
    ],
    [
      "\u001b\u200b\u001b",
      "This code has 3 invisible characters. They are shown in the code in a colour of their own. " +
        "2 of them are control characters, which are not copied.",
    ],
  ] as const) {
    it(`UI-46: explains ${JSON.stringify(text)}`, () => {
      show(`\`\`\`\n${text}\n\`\`\`\n`);
      expect(one("code-warning-text").textContent).toBe(says);
    });
  }
});

const lines = (count: number): string =>
  Array.from({ length: count }, (_, index) => `line ${index + 1}`).join("\n");

describe("the language", () => {
  const list = (): HTMLSelectElement => one("code-language") as HTMLSelectElement;
  const chosen = (): string | undefined => list().selectedOptions[0]?.text;
  const titles = (): string[] => [...list().options].map(({ text }) => text);
  const tokens = (): string[] =>
    [...box.querySelectorAll<HTMLElement>("[data-token]")].map(
      (piece) => `${piece.dataset["token"]} ${piece.textContent}`,
    );
  /** Lets the highlighter do all it wants. */
  const highlight = (): void => {
    for (let task = tools.tasks.shift(); task; task = tools.tasks.shift()) task();
  };
  const choose = (title: string): void => {
    list().selectedIndex = titles().indexOf(title);
    list().dispatchEvent(new Event("change"));
  };
  const KNOWN = [
    "Plain text",
    "Bash",
    "Diff",
    "Java",
    "JavaScript",
    "JSON",
    "Python",
    "TypeScript",
    "YAML",
  ];

  for (const [word, title, added] of [
    ["", "Java", []],
    ["TS", "TypeScript", []],
    ["java title=x", "Java", []],
    ["rust", "rust", ["rust"]],
    ["x".repeat(21), "Plain text", []],
    ["a\u3164", "Plain text", []],
    ["<b>", "Plain text", []],
  ] as const) {
    it(`UI-44: ${JSON.stringify(word)} after the fence is ${title}`, () => {
      show(`\`\`\`${word}\nclass A {}\n\`\`\`\n`);
      expect(chosen()).toBe(title);
      expect(titles()).toEqual([...KNOWN, ...added]);
      expect(list().getAttribute("aria-label")).toBe("Language of the code");
    });
  }

  it("UI-45, STYLE-8: the code is shown first and gets its colours after, in every block with a language", () => {
    show("```java\nclass A {}\n```\n\n```rust\nstruct A\n```\n\n> ```json\n> 1\n> ```\n");
    expect(tokens()).toEqual([]);
    highlight();
    expect(tokens()).toEqual(["keyword class", "name A", "number 1"]);
    expect(code()).toBe("class A {}");
  });

  it("UI-44, UI-47: a choice changes only the colours, and Plain text takes them away", async () => {
    show("```java\nclass A {}\n```\n");
    highlight();
    choose("Plain text");
    expect(tokens()).toEqual([]);
    choose("JavaScript");
    highlight();
    expect(tokens()).toEqual(["keyword class", "name A"]);
    expect(code()).toBe("class A {}");
    await press();
    expect(tools.copied).toEqual(["class A {}"]);
  });

  it("UI-44, UI-49: the choice holds while the text grows, in the same list, and not for another block", () => {
    show("```java\nclass A", "growing");
    const before = list();
    choose("Plain text");
    show("```java\nclass A {}\n```\n\n```java\nclass B\n```\n", "growing");
    highlight();
    const [first, second] = all("code-language") as HTMLSelectElement[];
    expect(first).toBe(before);
    expect(first?.selectedOptions[0]?.text).toBe("Plain text");
    expect(second?.selectedOptions[0]?.text).toBe("Java");
    expect(tokens()).toEqual(["keyword class", "name B"]);
  });

  it("UI-44, UI-49: a language that nobody named is guessed once the block has ended", () => {
    show("```\nconst a = 1;", "growing");
    highlight();
    expect(chosen()).toBe("Plain text");
    expect(tokens()).toEqual([]);
    show("```\nconst a = 1;\nlet b: string;\n```\n", "growing");
    expect(chosen()).toBe("TypeScript");
    expect(titles()).toEqual(KNOWN);
    highlight();
    expect(tokens()).toContain("keyword const");
    expect(code()).toBe("const a = 1;\nlet b: string;");
  });

  it("UI-44: a block without signs of a language is Plain text, and so is one with a word that says so", () => {
    show("```\nHello, world\n```\n\n```text\nconst a = 1;\n```\n");
    for (const each of all("code-language") as HTMLSelectElement[]) {
      expect(each.selectedOptions[0]?.text).toBe("Plain text");
    }
  });

  it("UI-44: the choice of the owner stays when the block ends and has a guess", () => {
    show("```\nconst a = 1;", "growing");
    choose("Python");
    show("```\nconst a = 1;\n```\n");
    expect(chosen()).toBe("Python");
  });

  it("UI-44: other code in the same block gets a guess of its own", () => {
    show("```\nconst a = 1;\n```\n");
    expect(chosen()).toBe("JavaScript");
    show("```\ndef f():\n```\n");
    expect(chosen()).toBe("Python");
    show("```\nHello\n```\n");
    expect(chosen()).toBe("Plain text");
  });

  it("UI-44: a word that is still arriving names its language once it is whole", () => {
    show("```ja", "growing");
    expect(titles().slice(KNOWN.length)).toEqual(["ja"]);
    show("```jav", "growing");
    expect(titles().slice(KNOWN.length)).toEqual(["jav"]);
    expect(chosen()).toBe("jav");
    show("```java\n", "growing");
    expect(titles()).toEqual(KNOWN);
    expect(chosen()).toBe("Java");
  });

  it("UI-45, UI-46: a mark inside a string stays a mark", () => {
    show('```json\n"a\u200bb"\n```\n');
    highlight();
    expect(tokens()).toEqual(['string "a', 'string b"']);
    expect(all("invisible")).toHaveLength(1);
  });

  it("UI-45: a block that has left the page is not coloured", () => {
    show("```java\nclass A\n```\n");
    box.replaceChildren();
    highlight();
    box.replaceChildren(...blocks.nodes);
    expect(tokens()).toEqual([]);
  });
});

describe("a long block", () => {
  const fenced = (count: number): string => `\`\`\`\n${lines(count)}\n\`\`\`\n`;
  const folded = (): boolean => one("code-block").hasAttribute("data-folded");

  it("UI-48: a block of 25 lines cannot be folded", () => {
    show(fenced(25));
    expect(folded()).toBe(false);
    for (const role of ["code-fold", "code-more", "code-rest"]) expect(all(role)).toHaveLength(0);
  });

  it("UI-48: a block of 26 lines is folded at first; either button unfolds and folds it", () => {
    show(fenced(26));
    const state = () => [
      folded(),
      one("code-rest").hidden,
      one("code-more").textContent,
      one("code-fold").getAttribute("aria-label"),
      one("code-more").getAttribute("aria-expanded"),
      one("code-fold").getAttribute("aria-expanded"),
      one("code-fold-arrow").textContent,
    ];
    const all26 = "Show all 26 lines";
    const closed = [true, true, all26, all26, "false", "false", "▸"];
    const open = [false, false, "Show less", "Show less", "true", "true", "▾"];
    expect(state()).toEqual(closed);

    one("code-more").click();
    expect(state()).toEqual(open);
    one("code-fold").click();
    expect(state()).toEqual(closed);
    one("code-fold").click();
    expect(state()).toEqual(open);
    one("code-more").click();
    expect(state()).toEqual(closed);

    const block = one("code-block");
    expect(tools.folds).toEqual([
      [block, false],
      [block, true],
      [block, false],
      [block, true],
    ]);
  });

  it("UI-48: a growing block folds with its 26th line, unless the owner unfolded it", () => {
    const growing = (count: number) => show(`\`\`\`\n${lines(count)}`, "growing");
    growing(25);
    expect(folded()).toBe(false);
    growing(26);
    expect(folded()).toBe(true);
    growing(27);
    expect(one("code-more").textContent).toBe("Show all 27 lines");

    const more = one("code-more");
    more.focus();
    more.click();
    growing(40);
    expect(folded()).toBe(false);
    expect(one("code-more")).toBe(more);
    show(fenced(40));
    expect(folded()).toBe(false);
  });

  it("UI-48: the blank lines at the end count until the block has ended", () => {
    show(`\`\`\`\n${lines(25)}\n\n\n`, "growing");
    expect(one("code-more").textContent).toBe("Show all 27 lines");
    show(`\`\`\`\n${lines(25)}\n\n\n\`\`\`\n`);
    expect(folded()).toBe(false);
    expect(all("code-more")).toHaveLength(0);
  });

  it("UI-47, UI-48: Copy takes the lines that are folded as well", async () => {
    show(fenced(134));
    expect(words()).toBe("Copy 134 lines");
    await press();
    expect(tools.copied).toEqual([lines(134)]);
  });
});

describe("the numbers of lines", () => {
  it("UI-51: only a block of more than 25 lines has them", () => {
    show(`\`\`\`\n${lines(25)}\n\`\`\`\n`);
    expect(all("code-line")).toHaveLength(0);
    show(`\`\`\`\n${lines(26)}\n\`\`\`\n`);
    expect(all("code-line")).toHaveLength(26);
    expect(code()).toBe(lines(26));
  });

  it("UI-48, UI-51: the blank lines at the end count until the block has ended", () => {
    show(`\`\`\`\n${lines(24)}\n\n\n`, "growing");
    expect(all("code-line")).toHaveLength(26);
    show(`\`\`\`\n${lines(24)}\n\n\n\`\`\`\n`, "growing");
    expect(all("code-line")).toHaveLength(0);
    expect(code()).toBe(lines(24));
    expect(one("code-end").textContent).toBe("⏎ ×2");
  });

  it("UI-47, UI-51: what is copied has no numbers", async () => {
    show(`\`\`\`\n${lines(30)}\n\`\`\`\n`);
    expect(words()).toBe("Copy 30 lines");
    await press();
    expect(tools.copied).toEqual([lines(30)]);
  });
});

describe("a block that grows", () => {
  it("UI-49: keeps its elements and the focus, and ends without being built anew", () => {
    show("```\na\n```\n\n```\nb", "growing");
    const before = [...all("code-block"), ...all("code-copy")];

    show("```\na\n```\n\n```\nb\nc\n```\n", "growing");
    show("```\na\n```\n\n```\nb\nc\n```\n\nd", "whole");

    expect([...all("code-block"), ...all("code-copy")]).toEqual(before);
    expect(all("code-copy").map((button) => button.firstChild?.textContent)).toEqual([
      "Copy 1 line",
      "Copy 2 lines",
    ]);
  });

  it("UI-47, UI-49: a block in a quote or a list learns that the answer has ended", () => {
    for (const text of ["> ```\n> a", "- b\n\n  ```\n  a"]) {
      show(text, "growing");
      expect(words(), text).toBe("Copy");
      const button = copy();
      show(text, "cut");
      expect(copy(), text).toBe(button);
      expect(words(), text).toBe("Copy 1 line of incomplete code");
      blocks = new ShownBlocks(document, tools, pictures);
    }
  });
});

describe("the words of a block in another language", () => {
  it("LANG-14: have the forms of the language for their numbers", () => {
    tools.texts = textsOf("ru", "ru-RU");
    blocks = new ShownBlocks(document, tools, pictures);
    const block = (lines: number): string => "```\n" + "a\n".repeat(lines) + "```";
    for (const [lines, said] of [
      [1, "Скопировать 1 строку"],
      [2, "Скопировать 2 строки"],
      [5, "Скопировать 5 строк"],
      [21, "Скопировать 21 строку"],
    ] as const) {
      show(block(lines));
      expect(words()).toBe(said);
    }
    show(block(32));
    expect(one("code-more").textContent).toBe("Показать весь код: 32 строки");
    show("```\na\u0001\u0002\u200b\n```");
    expect(one("code-warning-text").textContent).toBe(
      "В этом коде 3 невидимых знака. Такие знаки показаны в коде своим цветом. " +
        "2 управляющих знака не копируются.",
    );
  });
});

describe("browserTools", () => {
  it("UI-47: a page without a clipboard refuses to copy instead of failing", async () => {
    const { copy: put } = browserTools({ navigator: {} } as unknown as Window);
    await expect(put("a")).rejects.toThrow();
  });

  it("takes the clipboard, the pointer and the time from the window", async () => {
    const writeText = vi.fn(() => Promise.resolve());
    const matchMedia = vi.fn(() => ({ matches: true }));
    const setTimeout = vi.fn();
    const view = { navigator: { clipboard: { writeText } }, matchMedia, setTimeout };
    const real = browserTools(view as unknown as Window);
    const run = (): void => {};

    await real.copy("a");
    real.later(run, 5);

    expect(real.hovers()).toBe(true);
    expect(matchMedia).toHaveBeenCalledWith("(any-hover: hover)");
    expect(writeText).toHaveBeenCalledWith("a");
    expect(setTimeout).toHaveBeenCalledWith(run, 5);
  });
});
