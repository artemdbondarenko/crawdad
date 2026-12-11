import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { BUILTIN_LAYOUT } from "./builtin";
import { checkLayout } from "./format";

/** The examples of layout format 1, shared with the service. */
const examples = join(import.meta.dirname, "../../../../protocol/schema/examples/ui-layout");

function read(kind: "valid" | "invalid"): Array<[string, string]> {
  return readdirSync(join(examples, kind))
    .filter((file) => file.endsWith(".json"))
    .map((file) => [file, readFileSync(join(examples, kind, file), "utf8")]);
}

/** Parses the text as the page will and checks it; text that is not JSON is refused before the check. */
function check(text: string): ReturnType<typeof checkLayout> {
  let json: unknown;
  try {
    json = JSON.parse(text);
  } catch {
    return { refused: "not JSON" };
  }
  return checkLayout(json);
}

/** The example of the spec, section "Layout format 1". */
const specExample = (): unknown => {
  const spec = readFileSync(join(import.meta.dirname, "../../../../specs/client-ui.md"), "utf8");
  const section = spec.slice(spec.indexOf("### Layout format 1"));
  const block = /```json\n([\s\S]*?)```/.exec(section);
  if (!block?.[1]) throw new Error("The spec has no example of layout format 1");
  return JSON.parse(block[1]);
};

describe("checkLayout", () => {
  it.each(read("valid"))("LAYOUT-2: accepts %s", (_file, text) => {
    const result = check(text);
    expect(result.refused).toBeUndefined();
    expect(result.layout).toEqual(JSON.parse(text));
  });

  // JSON.parse keeps the last of duplicate keys, so the page cannot see them; the service refuses
  // such a file and serves `default` instead (`UIPKG-8`), so the page never gets it.
  const seenOnlyByTheService = new Set(["duplicate-key.json"]);

  it.each(read("invalid").filter(([file]) => !seenOnlyByTheService.has(file)))(
    "LAYOUT-3: refuses %s with a reason",
    (_file, text) => {
      const result = check(text);
      expect(result.layout).toBeUndefined();
      expect(result.refused).toMatch(/\w/);
    },
  );

  it("LAYOUT-2, UIPKG-9: accepts the built-in layout", () => {
    expect(checkLayout(BUILTIN_LAYOUT).layout).toEqual(BUILTIN_LAYOUT);
  });

  it("LAYOUT-2: accepts the example of the spec", () => {
    expect(checkLayout(specExample()).refused).toBeUndefined();
  });

  it("LAYOUT-3: says which widget is unknown, without repeating what the layout says otherwise", () => {
    const check = checkLayout({
      format: 1,
      variants: [{ root: { region: "app", slots: [{ slot: "main", widgets: ["chat-lst"] }] } }],
    });
    expect(check.refused).toBe('slot "main" names a widget the client does not have');
  });

  it("LAYOUT-3: refuses a media that is not a text", () => {
    const root = { region: "app", slots: [] };
    expect(checkLayout({ format: 1, variants: [{ media: 3, root }, { root }] }).refused).toBe(
      "the media of a variant is not a media query",
    );
  });
});
