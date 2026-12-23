import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { chooseAddress, type ChosenAddress } from "./settings.ts";

let folder: string;
let file: string;

beforeEach(() => {
  folder = mkdtempSync(join(tmpdir(), "crawdad-settings-"));
  file = join(folder, "settings.json");
});

afterEach(() => {
  rmSync(folder, { recursive: true });
});

function choose(...args: string[]): ChosenAddress {
  return chooseAddress(args, file, (path) => readFileSync(path, "utf8"));
}

describe("chooseAddress", () => {
  it("APP-5: opens the default address without an argument and a settings file", () => {
    expect(choose()).toEqual({ url: "http://127.0.0.1:8460/" });
  });

  it("APP-5: takes the address from the settings file", () => {
    writeFileSync(file, '{"address": "https://laptop:8460"}');

    expect(choose()).toEqual({ url: "https://laptop:8460/" });
  });

  it("APP-5: opens the default address when the settings file does not name one", () => {
    writeFileSync(file, "{}");

    expect(choose()).toEqual({ url: "http://127.0.0.1:8460/" });
  });

  it("APP-5: prefers the argument, even when the settings file cannot be read", () => {
    writeFileSync(file, "{");

    expect(choose("--address", "https://desk")).toEqual({ url: "https://desk/" });
    expect(choose("--address=https://desk")).toEqual({ url: "https://desk/" });
  });

  it("APP-6: names the argument as the source of a wrong address", () => {
    expect(choose("--address", "http://localhost:8460")).toEqual({
      error: { kind: "address", address: "http://localhost:8460", problem: "http_not_local" },
    });
  });

  it("APP-6: refuses --address without a value instead of opening the default one", () => {
    expect(choose("--address")).toHaveProperty("error");
  });

  it("APP-6: names the settings file as the source of a wrong address", () => {
    writeFileSync(file, '{"address": "ftp://laptop"}');

    expect(choose()).toEqual({
      error: { kind: "address", address: "ftp://laptop", file, problem: "not_web" },
    });
  });

  it.each([
    ["{", "unreadable"],
    ["[]", "not_object"],
    ["null", "not_object"],
    ['{"address": 8460}', "not_text"],
  ])("APP-6: refuses a settings file with %s", (content, kind) => {
    writeFileSync(file, content);

    expect(choose()).toHaveProperty("error", expect.objectContaining({ kind, file }));
  });

  it("APP-6: refuses a settings file it has no access to", () => {
    const denied = (): string => {
      throw Object.assign(new Error("EACCES: permission denied"), { code: "EACCES" });
    };

    expect(chooseAddress([], file, denied)).toEqual({
      error: { kind: "unreadable", file, error: "EACCES: permission denied" },
    });
  });
});
