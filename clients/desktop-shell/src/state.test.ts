import { mkdtempSync, readFileSync, rmSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import { readState, writeState } from "./state.ts";

const folder = mkdtempSync(join(tmpdir(), "crawdad-state-"));
const file = join(folder, "state.json");

afterEach(() => {
  rmSync(file, { force: true });
});

function read(path: string): string {
  return readFileSync(path, "utf8");
}

describe("state", () => {
  it("reads what it wrote, in a file only the owner can read", () => {
    writeState(file, { window: { width: 800 } });

    expect(readState(file, read)).toEqual({ window: { width: 800 } });
    expect(statSync(file).mode & 0o777).toBe(0o600);
  });

  it.each([
    ["no file", undefined],
    ["broken JSON", "{"],
    ["a list", "[]"],
    ["null", "null"],
  ])("starts from nothing with %s", (_, content) => {
    expect(readState(file, (path) => (content === undefined ? read(path) : content))).toEqual({});
  });
});
