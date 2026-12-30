import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { parseAnswer, textsOf } from "@crawdad/shared";
import type { CodeTools } from "./code-block";
import { HighlightQueue } from "./highlighter";
import { ShownBlocks } from "./markdown";
import { TextPictures } from "./widgets/picture-view";

const tools: CodeTools = {
  texts: textsOf("en"),
  copy: () => Promise.resolve(),
  hovers: () => true,
  later: () => {},
  folded: () => {},
  highlights: new HighlightQueue({ now: () => 0, later: () => {} }),
};

const pictures = new TextPictures(document, tools.texts, () => {});

/** The answer as the page builds it, in a container of its own. */
function render(answer: string): HTMLElement {
  const blocks = parseAnswer(answer, "1.0");
  if (!blocks) throw new Error(`shown as text: ${answer}`);
  const box = document.createElement("div");
  const shown = new ShownBlocks(document, tools, pictures);
  shown.update(blocks, "whole");
  box.append(...shown.nodes);
  return box;
}

/** Attributes an element of rendered content may have (`STYLE-5`). */
const ALLOWED: Record<string, readonly string[]> = { A: ["href", "target", "rel"], OL: ["start"] };

describe("ShownBlocks", () => {
  it("STYLE-5: builds the plain semantic element of every construct", () => {
    const box = render(
      "# Plan\n\nRun **ls** in *this* `dir`.\n\n> quoted\n\n- one\n- two\n\n3) three",
    );

    expect(box.innerHTML).toBe(
      "<h1>Plan</h1><p>Run <strong>ls</strong> in <em>this</em> <code>dir</code>.</p>" +
        "<blockquote><p>quoted</p></blockquote><ul><li><p>one</p></li><li><p>two</p></li></ul>" +
        '<ol start="3"><li><p>three</p></li></ol>',
    );
    const code = render("```sh\nls -l\n```").querySelector("[data-role=code-block] > pre");
    expect(code?.outerHTML).toBe('<pre lang=""><code>ls -l</code></pre>');
  });

  it("STYLE-5, MD-16: carries no class, no style and no attribute but those of a link and a list", () => {
    const box = render("## *a* [b](https://e.example/)\n\n2. c\n\n> - `d`");

    for (const element of box.querySelectorAll("*")) {
      const names = element.getAttributeNames();
      expect(
        names.every((name) => ALLOWED[element.tagName]?.includes(name)),
        element.outerHTML,
      ).toBe(true);
    }
  });

  it("UI-11, MD-4: markup the agent writes is text, so nothing loads and nothing runs", () => {
    const answer =
      '<img src=x onerror="alert(1)"> ![i](https://e.example/i.png) <script>x</script>';
    const box = render(answer);

    expect(box.querySelectorAll("img, script")).toHaveLength(0);
    expect(box.textContent).toBe(answer);
  });

  it("MD-10, STYLE-5: a link opens its address in a new tab, without access to the page, and shows it", () => {
    const box = render("See [the *docs*](HTTPS://Example.COM/a).");
    const link = box.querySelector("a");

    expect(link?.getAttribute("href")).toBe("https://example.com/a");
    expect(link?.getAttribute("target")).toBe("_blank");
    expect(link?.getAttribute("rel")).toBe("noopener noreferrer");
    expect(box.textContent).toBe("See the docs (https://example.com/a).");
  });

  it("MD-5, MD-7: text and code keep their line breaks and spaces", () => {
    const box = render("  a  \n   b\n\n```\n  x\n\n y\n```");

    expect(box.querySelector("p")?.textContent).toBe("  a  \n   b");
    expect(box.querySelector("pre")?.textContent).toBe("  x\n\n y");
  });

  it("UI-46: invisible characters in code are marks, and the same signs the agent writes are text", () => {
    const box = render("```\n\u202elet a\u200b = '⟨RLO⟩';\n```\n\nout\u200bside `in\u200bline`");

    const marks = [...box.querySelectorAll("[data-role=invisible]")];
    expect(marks.map((element) => element.textContent)).toEqual(["⟨RLO⟩", "⟨U+200B⟩"]);
    expect(box.querySelector("code")?.textContent).toBe("⟨RLO⟩let a⟨U+200B⟩ = '⟨RLO⟩';");
    expect(marks.every((element) => element.parentElement?.parentElement?.tagName === "PRE")).toBe(
      true,
    );
    expect(marks[0]?.getAttributeNames()).toEqual(["data-role"]);
  });

  it("UI-46, UI-49: a mark of code that grows stays, and one that goes on counts further", () => {
    const shown = new ShownBlocks(document, tools, pictures);
    const box = document.createElement("div");
    const show = (answer: string) => {
      shown.update(parseAnswer(answer, "1.0") ?? [], "growing");
      box.replaceChildren(...shown.nodes);
    };
    show("```\na\u200b b\u3164");
    const [first] = box.querySelectorAll("[data-role=invisible]");
    show("```\na\u200b b\u3164\u3164 c");
    expect(box.querySelector("[data-role=invisible]")).toBe(first);
    expect(box.querySelector("code")?.textContent).toBe("a⟨U+200B⟩ b⟨U+3164 ×2⟩ c");
    show("```\na");
    expect(box.querySelector("code")?.textContent).toBe("a");
  });

  it("MD-16: the page never builds elements from a string of HTML", () => {
    for (const file of [
      "markdown.ts",
      "code-block.ts",
      "code-lines.ts",
      "highlighter.ts",
      "invisible.ts",
      "place.ts",
      join("widgets", "conversation.ts"),
      join("..", "..", "shared", "src", "code", "highlight.ts"),
    ]) {
      const source = readFileSync(join(import.meta.dirname, file), "utf8");
      expect(source, file).not.toMatch(
        /innerHTML|outerHTML|insertAdjacentHTML|DOMParser|createContextualFragment/,
      );
    }
  });
});
