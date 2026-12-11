import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { PUBLIC } from "../css.test-helper";
import { BUILTIN_LAYOUT } from "./builtin";

const read = (file: string): unknown => JSON.parse(readFileSync(file, "utf8"));

describe("the built-in layout", () => {
  it("UIPKG-9, PAGE-6: is the layout of default that the service serves", () => {
    expect(BUILTIN_LAYOUT).toEqual(read(join(PUBLIC, "ui", "layout.json")));
  });

  it("UIPKG-9: is the layout of default among the shared examples", () => {
    const example = join(PUBLIC, "..", "..", "..", "protocol", "schema", "examples", "ui-layout");
    expect(BUILTIN_LAYOUT).toEqual(read(join(example, "valid", "default.json")));
  });
});
