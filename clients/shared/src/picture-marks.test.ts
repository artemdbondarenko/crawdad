import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { pictureMarks } from "./index";

const ROOT = join(import.meta.dirname, "..", "..", "..");

/** The examples the service is tested with too. */
const VECTORS = JSON.parse(
  readFileSync(join(ROOT, "protocol", "vectors", "agent-pictures.json"), "utf8"),
) as { name: string; text: string; sources: string[] }[];

const sources = (text: string) => pictureMarks(text).map(({ source }) => source);

/** The code spans of a cell of a table, read as CommonMark reads them. */
function codeSpans(cell: string): string[] {
  return [...cell.matchAll(/(?<!`)(`+)(?!`)([\s\S]*?[^`])\1(?!`)/g)].map(([, , content = ""]) =>
    /^ .*\S.* $/.test(content) ? content.slice(1, -1) : content,
  );
}

describe("the images of a text segment (PIC-21)", () => {
  for (const { name, text, sources: expected } of VECTORS) {
    it(`finds ${name}`, () => {
      expect(sources(text)).toEqual(expected);
    });
  }

  it("says where each image is", () => {
    const text = "one\r\n![a](a.png) and\n > ![b](<b c.png> 'title').";

    expect(pictureMarks(text).map(({ start, end }) => text.slice(start, end))).toEqual([
      "![a](a.png)",
      "![b](<b c.png> 'title')",
    ]);
  });

  it("agrees with the table of the specification", () => {
    const spec = readFileSync(join(ROOT, "specs", "markdown.md"), "utf8");
    const table =
      spec.slice(spec.indexOf("### Images: test vectors")).split(/\n(?=###? )/)[0] ?? "";
    const rows = table.split("\n").filter((line) => line.startsWith("| `"));

    expect(rows.length).toBeGreaterThan(15);
    for (const row of rows) {
      const [text = "", destinations = ""] = row.slice(1, -1).split(" | ");
      const expected = destinations.trim().startsWith("none") ? [] : codeSpans(destinations);
      expect(sources(codeSpans(text).join("\n")), row).toEqual(expected);
    }
  });

  it("reads many images inside one another in time", { timeout: 5000 }, () => {
    expect(sources("![](".repeat(200_000) + "a" + ")".repeat(200_000))).toHaveLength(1);
  });

  for (const piece of ["![", "![](", '![](a "', "![](a '![](a \"", "![](<", "![](a (", "[", "\\"]) {
    it(`reads a text of ${piece} without end in time`, { timeout: 5000 }, () => {
      expect(pictureMarks("![" + piece.repeat(260_000 / piece.length))).toEqual([]);
    });
  }
});
