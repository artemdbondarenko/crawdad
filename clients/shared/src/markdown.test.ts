import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import {
  MARKDOWN_VERSIONS,
  parseAnswer,
  webAddress,
  type CodeBlock,
  type MarkdownBlock,
  type MarkdownInline,
  type PictureOutcome,
} from "./markdown";
import { pictureMarks } from "./picture-marks";

const SPEC = readFileSync(
  join(import.meta.dirname, "..", "..", "..", "specs", "markdown.md"),
  "utf8",
);

/** The rows of the first table after a heading of the spec, as cells; `\|` is a pipe inside a cell. */
function tableAfter(heading: string): string[][] {
  const rest = SPEC.slice(SPEC.indexOf(`\n${heading}\n`) + heading.length + 2);
  const lines = rest.split("\n");
  const start = lines.findIndex((line) => line.startsWith("|"));
  const rows: string[][] = [];
  for (const line of lines.slice(start + 2)) {
    if (!line.startsWith("|")) break;
    rows.push(
      line
        .slice(1, -1)
        .split(/(?<!\\)\|/)
        .map((cell) => cell.trim().replaceAll("\\|", "|")),
    );
  }
  return rows;
}

/** The code spans of a cell, read as CommonMark reads them. */
function codeSpans(cell: string): string[] {
  return [...cell.matchAll(/(?<!`)(`+)(?!`)([\s\S]*?[^`])\1(?!`)/g)].map(([, , content = ""]) =>
    content.length > 1 && content.startsWith(" ") && content.endsWith(" ") && content.trim() !== ""
      ? content.slice(1, -1)
      : content,
  );
}

const text = (value: string): MarkdownInline => ({ kind: "text", text: value });
const paragraph = (...children: MarkdownInline[]): MarkdownBlock => ({
  kind: "paragraph",
  children,
});

/** The parse of an answer of the only version there is; it is never shown as text here. */
function parse(answer: string): MarkdownBlock[] {
  const blocks = parseAnswer(answer, "1.0");
  if (!blocks) throw new Error(`shown as text: ${answer}`);
  return blocks;
}

/** All the text of a parse, in order, as the page would show it without the addresses of links. */
function plain(blocks: readonly (MarkdownBlock | MarkdownInline)[]): string {
  return blocks
    .map((node) => {
      if ("children" in node) return plain(node.children);
      if ("items" in node) return node.items.map(plain).join("\n");
      return "text" in node ? node.text : "";
    })
    .join("");
}

/** Every link of a parse, wherever it is. */
function links(blocks: readonly (MarkdownBlock | MarkdownInline)[]): string[] {
  return blocks.flatMap((node) => {
    const own = node.kind === "link" ? [node.href] : [];
    if ("children" in node) return [...own, ...links(node.children)];
    if ("items" in node) return node.items.flatMap(links);
    return own;
  });
}

/** What each answer of the table "Examples" is in the dialect; the test below keeps it equal to the spec. */
const EXAMPLES: Record<string, MarkdownBlock[]> = {
  "Run **ls** in *this* folder.": [
    paragraph(
      text("Run "),
      { kind: "strong", children: [text("ls")] },
      text(" in "),
      { kind: "emphasis", children: [text("this")] },
      text(" folder."),
    ),
  ],
  "Use `a + b`.": [paragraph(text("Use "), { kind: "code", text: "a + b" }, text("."))],
  "# Plan": [{ kind: "heading", level: 1, children: [text("Plan")] }],
  "> quoted": [{ kind: "quote", children: [paragraph(text("quoted"))] }],
  "- one\n- two": [
    {
      kind: "list",
      ordered: false,
      start: 1,
      items: [[paragraph(text("one"))], [paragraph(text("two"))]],
    },
  ],
  "2) second": [{ kind: "list", ordered: true, start: 2, items: [[paragraph(text("second"))]] }],
  "```sh\nls\n```": [{ kind: "code", text: "ls", language: "sh", closed: true, ended: false }],
  "line one\nline two": [paragraph(text("line one\nline two"))],
  "Title\n---": [paragraph(text("Title\n---"))],
  "    indented": [paragraph(text("    indented"))],
  "| a | b |": [paragraph(text("| a | b |"))],
  "&lt;b&gt;": [paragraph(text("&lt;b&gt;"))],
  "<b>bold</b>": [paragraph(text("<b>"), text("bold"), text("</b>"))],
  "![logo](https://example.com/logo.png)": [
    paragraph(text("![logo](https://example.com/logo.png)")),
  ],
  "![logo](/tmp/logo.png)": [paragraph(text("![logo](/tmp/logo.png)"))],
  "[docs](https://example.com/)": [
    paragraph({ kind: "link", href: "https://example.com/", children: [text("docs")] }),
  ],
  "[a.txt](/home/owner/a.txt)": [paragraph(text("[a.txt](/home/owner/a.txt)"))],
  "~~gone~~": [paragraph(text("~~gone~~"))],
  "[*a*][1]": [paragraph(text("["), { kind: "emphasis", children: [text("a")] }, text("][1]"))],
};

/** Joins the text nodes that follow each other, so that how the parser splits text does not matter. */
function merged(blocks: MarkdownBlock[]): MarkdownBlock[] {
  const inlines = (nodes: MarkdownInline[]): MarkdownInline[] =>
    nodes.reduce<MarkdownInline[]>((all, node) => {
      const last = all.at(-1);
      if (node.kind === "text" && last?.kind === "text")
        return [...all.slice(0, -1), text(last.text + node.text)];
      if (node.kind === "emphasis" || node.kind === "strong" || node.kind === "link") {
        return [...all, { ...node, children: inlines(node.children) }];
      }
      return [...all, node];
    }, []);
  return blocks.map((block) => {
    switch (block.kind) {
      case "paragraph":
      case "heading":
        return { ...block, children: inlines(block.children) };
      case "quote":
        return { ...block, children: merged(block.children) };
      case "list":
        return { ...block, items: block.items.map(merged) };
      case "code":
        return block;
    }
  });
}

describe("the examples of the spec", () => {
  const rows = tableAfter("### Examples").map(([answer = ""]) => codeSpans(answer).join("\n"));

  it("MD-1: every example of the spec has its expected parse here, and no other", () => {
    expect(rows.sort()).toEqual(Object.keys(EXAMPLES).sort());
  });

  for (const [answer, blocks] of Object.entries(EXAMPLES)) {
    it(`MD-1–MD-8: ${JSON.stringify(answer)}`, () => {
      expect(merged(parse(answer))).toEqual(merged(blocks));
    });
  }
});

describe("webAddress", () => {
  const vectors = tableAfter("### Links: test vectors");

  it("MD-9: the spec has its vectors", () => {
    expect(vectors.length).toBeGreaterThan(20);
  });

  for (const [destination = "", link = "", shown = ""] of vectors) {
    const [address = ""] = codeSpans(destination);
    if (link === "yes") {
      it(`MD-9, MD-10: ${address} is a link to ${codeSpans(shown)[0]}`, () => {
        expect(webAddress(address)).toBe(codeSpans(shown)[0]);
      });
    } else {
      it(`MD-9: ${address} is text: ${shown}`, () => {
        expect(webAddress(address)).toBeUndefined();
      });
    }
  }

  it("MD-9: a space, a control character or DEL makes it text", () => {
    expect(webAddress("https://example.com/a b")).toBeUndefined();
    expect(webAddress("https://example.com/\u0001")).toBeUndefined();
    expect(webAddress("https://example.com/\u007f")).toBeUndefined();
  });

  it("MD-9: a password alone, or a backslash anywhere, makes it text", () => {
    expect(webAddress("https://:pw@example.com/")).toBeUndefined();
    expect(webAddress("https://example.com/a\\b")).toBeUndefined();
  });

  it("MD-9: an address the URL Standard does not parse is text", () => {
    expect(webAddress("https://exa%mple.com/")).toBeUndefined();
  });
});

describe("links", () => {
  for (const [answer = ""] of tableAfter(
    "And these inline links are text whatever their destination:",
  )) {
    const source = codeSpans(answer).join("\n\n");
    it(`MD-8: ${JSON.stringify(source)} is text`, () => {
      const blocks = parse(source);
      expect(links(blocks)).toEqual([]);
      expect(plain(blocks)).toContain(codeSpans(answer)[0]);
    });
  }

  it("MD-8: the text of a link holds other inlines, and the address opened is the one shown", () => {
    expect(parse("See [the *docs*](HTTPS://Example.COM/a).")).toEqual([
      paragraph(
        text("See "),
        {
          kind: "link",
          href: "https://example.com/a",
          children: [text("the "), { kind: "emphasis", children: [text("docs")] }],
        },
        text("."),
      ),
    ]);
  });

  it("MD-4: a refused link is text whole, with nothing recognised inside it", () => {
    expect(parse("[a *b*](/home/x) and [x](https://github.com@evil.example/)")).toEqual([
      paragraph(
        text("[a *b*](/home/x)"),
        text(" and "),
        text("[x](https://github.com@evil.example/)"),
      ),
    ]);
  });

  it("MD-11: a bare address and an autolink are text", () => {
    expect(merged(parse("https://example.com/ <https://example.com/>"))).toEqual([
      paragraph(text("https://example.com/ <https://example.com/>")),
    ]);
  });
});

describe("code spans", () => {
  const rows = tableAfter("### Code spans: test vectors").filter(
    ([, span]) => span !== "cannot be written",
  );

  it("MD-12: the spec has its vectors", () => {
    expect(rows.length).toBeGreaterThan(4);
  });

  for (const [string = "", span = ""] of rows) {
    const [source = ""] = codeSpans(span);
    const [expected = ""] = codeSpans(string);
    it(`MD-12: ${JSON.stringify(source)} is the code span ${JSON.stringify(expected)}`, () => {
      expect(parse(source)).toEqual([paragraph({ kind: "code", text: expected })]);
    });
  }
});

describe("text", () => {
  it("MD-5: line endings, spaces and tabs are kept; a backslash or two spaces are not a break", () => {
    expect(merged(parse("  a  \n   b\\\n\tc  "))).toEqual([
      paragraph(text("  a  \n   b\\\n\tc  ")),
    ]);
  });

  it("MD-3: a backslash escape gives the character it escapes", () => {
    expect(merged(parse("\\*a\\* \\<b> \\\\"))).toEqual([paragraph(text("*a* <b> \\"))]);
  });

  it("MD-4: raw HTML and a comment are shown whole, with nothing recognised inside them", () => {
    expect(merged(parse("<b title='*x*'> *y* <!-- *z* -->"))).toEqual([
      paragraph(
        text("<b title='*x*'> "),
        { kind: "emphasis", children: [text("y")] },
        text(" <!-- *z* -->"),
      ),
    ]);
  });

  it("MD-4: an image, also in the text of a link, is shown as written", () => {
    expect(
      merged(
        parse("![a *b*](https://e.example/) [![i](https://e.example/i.png)](https://e.example/)"),
      ),
    ).toEqual([
      paragraph(text("![a *b*](https://e.example/) "), {
        kind: "link",
        href: "https://e.example/",
        children: [text("![i](https://e.example/i.png)")],
      }),
    ]);
  });

  it("MD-2: a thematic break, a setext underline and an HTML block are lines of a paragraph", () => {
    expect(merged(parse("Title\n===\n***\n<div>\nx\n</div>"))).toEqual([
      paragraph(text("Title\n===\n***\n<div>\nx\n</div>")),
    ]);
  });

  it("MD-2: a thematic break and an HTML block are text also where a block begins", () => {
    expect(merged(parse("***\n\n<pre>\n\n*x*\n</pre>"))).toEqual([
      paragraph(text("***")),
      paragraph(text("<pre>")),
      paragraph({ kind: "emphasis", children: [text("x")] }, text("\n</pre>")),
    ]);
  });

  it("MD-2: a line that would be a thematic break is text", () => {
    expect(merged(parse("* * *\n\n- - -"))).toEqual([
      paragraph(text("* * *")),
      paragraph(text("- - -")),
    ]);
  });

  it("MD-2: a block of the dialect still begins after a line of a paragraph", () => {
    expect(merged(parse("a\n# b\n> c\n- d\n1. e\n```\nf\n```"))).toEqual([
      paragraph(text("a")),
      { kind: "heading", level: 1, children: [text("b")] },
      { kind: "quote", children: [paragraph(text("c"))] },
      { kind: "list", ordered: false, start: 1, items: [[paragraph(text("d"))]] },
      { kind: "list", ordered: true, start: 1, items: [[paragraph(text("e"))]] },
      { kind: "code", text: "f", closed: true, ended: false },
    ]);
  });

  it("MD-7: a code block holds its lines as they are, with nothing recognised inside", () => {
    expect(parse("~~~\n  *x* <b>\n\n[a](https://e.example/)\n~~~")).toEqual([
      {
        kind: "code",
        text: "  *x* <b>\n\n[a](https://e.example/)",
        closed: true,
        ended: false,
      },
    ]);
  });
});

/** Every fenced block of a parse, wherever it is. */
function codes(blocks: readonly MarkdownBlock[]): CodeBlock[] {
  return blocks.flatMap((block) => {
    if (block.kind === "code") return [block];
    if (block.kind === "quote") return codes(block.children);
    return block.kind === "list" ? block.items.flatMap(codes) : [];
  });
}

describe("the language of a block of code", () => {
  for (const [info, language] of [
    ["js", "js"],
    ["  C++ title=a.cpp", "C++"],
    ["js\u00a0evil", "js"],
    ["js\u2003evil", "js"],
    ["js\u0085evil", "js"],
    ["js\tevil", "js"],
    ["\u3164", "\u3164"],
    ["<b>x</b> y", "<b>x</b>"],
    ["", undefined],
    ["  ", undefined],
  ] as const) {
    it(`MD-7: ${JSON.stringify(info)} names ${JSON.stringify(language)}`, () => {
      const [code] = codes(parse(`~~~${info}\nx\n~~~\n`));
      expect(code?.language).toBe(language);
      // What stands after the word is not kept anywhere.
      expect(JSON.stringify(code)).not.toMatch(/evil|title/);
    });
  }

  it("MD-7: a block without a word has no language at all", () => {
    expect(codes(parse("```\nx\n```\n"))[0]).not.toHaveProperty("language");
  });
});

describe("the end of a block of code", () => {
  /** Of the first block: its text, whether its closing fence is there and whether it has ended. */
  for (const [answer, text, closed, ended] of [
    ["```\na\n```\n", "a", true, true],
    ["```\na\n```", "a", true, false],
    ["```\na\n```  \n", "a", true, true],
    ["```\na\n", "a", false, false],
    ["```\na\n``", "a\n``", false, false],
    ["```", "", false, false],
    ["```\n", "", false, false],
    ["```\n```\n", "", true, true],
    ["```\n\n```\n", "\n", true, true],
    ["```\na\n\n```\n", "a\n\n", true, true],
    ["```\na\n\n\n```\n", "a\n\n\n", true, true],
    ["````\na\n```\nb\n````\n", "a\n```\nb", true, true],
    ["````\na\n```\n", "a\n```", false, false],
    ["```\na\n`````\n", "a", true, true],
    ["~~~\na\n```\n", "a\n```", false, false],
    ["```\na\n```\nb", "a", true, true],
    ["```\na\n```\n```\nb", "a", true, true],
    ["```\na\n```\n- ", "a", true, true],
    ["   ```\n   a\n   ```\n", "a", true, true],
    ["> ```\n> a\n> ```\n", "a", true, true],
    ["> ```\n> a\n> ```", "a", true, false],
    ["> ```\n> a\n", "a", false, false],
    ["> ```\n> a\n\nb", "a", false, true],
    ["- ```\n  a\n  ```\n", "a", true, true],
    ["- ```\n  a\n  ```", "a", true, false],
    ["- ```\n  a\n- b", "a", false, true],
    ["1. > ```\n   > a\n   > ```\n", "a", true, true],
    ["```\r\na\r\n```\r\n", "a", true, true],
  ] as const) {
    it(`MD-7, UI-49: ${JSON.stringify(answer)}`, () => {
      expect(codes(parse(answer))[0]).toEqual({ kind: "code", text, closed, ended });
    });
  }

  it("UI-49: only the last block of a text can still grow", () => {
    const all = codes(parse("```\na\n```\n\n> ```\n> b\n\n- ```\n  c"));
    expect(all.map(({ text, ended }) => [text, ended])).toEqual([
      ["a", true],
      ["b", true],
      ["c", false],
    ]);
  });
});

describe("limits", () => {
  it("MD-13: the ninth level of quotes is text", () => {
    const [block] = merged(parse(`${"> ".repeat(9)}*x*`));
    let level: MarkdownBlock | undefined = block;
    for (let depth = 0; depth < 8; depth++) {
      expect(level?.kind).toBe("quote");
      level = level?.kind === "quote" ? level.children[0] : undefined;
    }
    expect(level).toEqual(paragraph(text("> "), { kind: "emphasis", children: [text("x")] }));
  });

  it("MD-13: quotes and list items count together", () => {
    const answer = Array.from(
      { length: 9 },
      (_, depth) => `${"  ".repeat(depth)}- item ${depth + 1}`,
    ).join("\n");
    const deepest = (blocks: MarkdownBlock[], depth: number): number =>
      Math.max(
        depth,
        ...blocks.map((block) =>
          block.kind === "list"
            ? Math.max(...block.items.map((item) => deepest(item, depth + 1)))
            : depth,
        ),
      );
    const blocks = parse(`> ${answer.replaceAll("\n", "\n> ")}`);
    expect(blocks[0]?.kind).toBe("quote");
    expect(deepest(blocks[0]?.kind === "quote" ? blocks[0].children : [], 1)).toBe(8);
    expect(plain(blocks)).toContain("- item 9");
  });

  it("MD-15: an answer of 262,144 bytes is rendered, one byte more is text", () => {
    const fits = `*a*${"x".repeat(262_141)}`;
    expect(parseAnswer(fits, "1.0")).toBeDefined();
    expect(parseAnswer(`${fits}x`, "1.0")).toBeUndefined();
  });

  it("MD-15: the limit is in bytes of UTF-8, not in characters", () => {
    expect(parseAnswer("\u00e9".repeat(131_072), "1.0")).toBeDefined();
    expect(parseAnswer("\u00e9".repeat(131_073), "1.0")).toBeUndefined();
  });
});

describe("images", () => {
  const PICTURE = { address: "/pictures/s1/p1", width: 40, height: 30 };
  const shown = (description: string): MarkdownInline => ({
    kind: "picture",
    picture: PICTURE,
    description,
  });
  const picture = (source: string): PictureOutcome => ({ source, picture: PICTURE });
  const parseWith = (answer: string, pictures?: Record<number, PictureOutcome>) =>
    parseAnswer(answer, "1.0", pictures);

  it("MD-22: shows what the service said of an image in its place", () => {
    const answer = "Here ![a *b* \\] c](/tmp/a.png 'title') ![d](b.png) ![](c.png) ![e](f.png) end";
    expect(
      parseWith(answer, {
        1: picture("/tmp/a.png"),
        2: { source: "b.png", shown: true },
        3: { source: "c.png", problem: "missing" },
      }),
    ).toEqual([
      paragraph(
        text("Here "),
        shown("a *b* ] c"),
        text(" "),
        { kind: "described", description: "d" },
        text(" "),
        text("![](c.png)"),
        { kind: "problem", problem: "missing" },
        text(" "),
        text("![e](f.png)"),
        text(" end"),
      ),
    ]);
  });

  it("MD-22, PIC-21: an image in code counts as a place and stays code", () => {
    const answer = "```\n![x](a.png)\n```\n`![y](b.png)` ![z](c.png)";
    expect(
      parseWith(answer, { 1: picture("a.png"), 2: picture("b.png"), 3: picture("c.png") }),
    ).toEqual([
      { kind: "code", text: "![x](a.png)", closed: true, ended: true },
      paragraph({ kind: "code", text: "![y](b.png)" }, text(" "), shown("z")),
    ]);
  });

  it("MD-22: finds the place of an image inside every block and emphasis", () => {
    const image = (n: number) => `![${n}](${n}.png)`;
    const answer = [
      `# ${image(1)} #`,
      `> ${image(2)}\n> **bold ${image(3)}** *${image(4)}*`,
      `- one\n  ${image(5)}\n- > ${image(6)}`,
      `\\!${image(7)} \\\\${image(7)}`,
      `${"> ".repeat(10)}${image(8)}`,
      image(9),
    ].join("\n\n");
    const outcomes = Object.fromEntries(
      Array.from({ length: 9 }, (_, index) => [index + 1, picture(`${index + 1}.png`)]),
    );
    const found: string[] = [];
    const collect = (nodes: readonly (MarkdownBlock | MarkdownInline)[]): void => {
      for (const node of nodes) {
        if (node.kind === "picture") found.push(node.description);
        else if ("children" in node) collect(node.children);
        else if ("items" in node) node.items.forEach(collect);
      }
    };
    // `\\!![7]` is an escaped mark and an image, so 7 is there twice and moves the ones after it.
    collect(
      parseWith(answer, {
        ...outcomes,
        8: picture("7.png"),
        9: picture("8.png"),
        10: picture("9.png"),
      }) ?? [],
    );
    expect(found).toEqual(["1", "2", "3", "4", "5", "6", "7", "7", "8", "9"]);
  });

  it("MD-22: an image is text when the service spoke of another one, or it is inside a link", () => {
    const linked = "[![a](a.png)](https://example.com/)";
    expect(parseWith("![a](a.png)", { 1: picture("b.png") })).toEqual([
      paragraph(text("![a](a.png)")),
    ]);
    expect(plain(parseWith(linked, { 1: picture("a.png") }) ?? [])).toBe("![a](a.png)");
  });

  it("MD-22: an image that CommonMark ends elsewhere than the service is text", () => {
    const answer = "![`](https://x.y/)!*\f<~~~_` #](d.png)";
    const [mark] = pictureMarks(answer);
    expect(mark?.source).toBe("https://x.y/");
    expect(JSON.stringify(parseWith(answer, { 1: picture("https://x.y/") }))).not.toContain(
      '"picture"',
    );
  });

  it("MD-22: no text gets an address that the service did not give", () => {
    for (const source of ["https://evil.example/a.png", "/pair", "//evil.example/a.png"]) {
      const answer = `![a](${source})`;
      for (const outcomes of [undefined, { 1: { source, problem: "missing" } as const }])
        expect(JSON.stringify(parseWith(answer, outcomes))).not.toContain('"picture"');
    }
  });

  it("MD-22: each picture is shown once and in the order of the images, whatever is around them", () => {
    const parts = [
      "![a](a.png)",
      "`",
      "\n",
      "> ",
      "- ",
      "    ",
      "\\",
      "```",
      "**",
      "[",
      "](b)",
      "x ",
      "# ",
      "1. ",
      "\t",
      "<",
    ];
    let state = 7;
    const next = (limit: number) => (state = (state * 48271) % 2147483647) % limit;
    for (let run = 0; run < 3000; run++) {
      let count = 0;
      const answer = Array.from({ length: 1 + next(14) }, () => parts[next(parts.length)] ?? "")
        .join("")
        .replaceAll("a.png", () => `${++count}.png`);
      const marks = pictureMarks(answer);
      const outcomes = Object.fromEntries(
        marks.map(({ source }, index) => [
          index + 1,
          { source, picture: { ...PICTURE, address: source } },
        ]),
      );
      const check = (
        nodes: readonly (MarkdownBlock | MarkdownInline)[],
        before: string[],
      ): void => {
        for (const node of nodes) {
          if (node.kind === "picture") before.push(node.picture.address ?? "");
          else if ("children" in node) check(node.children, before);
          else if ("items" in node) node.items.forEach((item) => check(item, before));
        }
      };
      const found: string[] = [];
      check(parseWith(answer, outcomes) ?? [], found);
      const order = found.map((source) => marks.findIndex((mark) => mark.source === source));
      expect(order, answer).toEqual([...new Set(order)].sort((a, b) => a - b));
    }
  });
});

describe("an answer under way", () => {
  it("MD-21: an emphasis that is not closed yet is text", () => {
    expect(merged(parse("a **b"))).toEqual([paragraph(text("a **b"))]);
  });

  it("MD-21, MD-7: a code block that is not closed yet is already code", () => {
    expect(parse("text\n```sh\nls")).toEqual([
      paragraph(text("text")),
      { kind: "code", text: "ls", language: "sh", closed: false, ended: false },
    ]);
  });
});

describe("versions", () => {
  it("MD-20: the client renders version 1.0", () => {
    expect(MARKDOWN_VERSIONS).toEqual(["1.0"]);
  });

  for (const version of [undefined, "", "1", "x.y", "1.0.0", "1.1", "2.0"]) {
    it(`MD-20: version ${JSON.stringify(version)} shows the answer as text`, () => {
      expect(parseAnswer("**a**", version)).toBeUndefined();
    });
  }
});
