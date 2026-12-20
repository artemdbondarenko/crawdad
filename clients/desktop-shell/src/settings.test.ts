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
      error:
        'The address "http://localhost:8460" from the argument --address cannot be used: over http ' +
        "only 127.0.0.1 with a port is allowed. Use http://127.0.0.1:<port> or https://<name>:<port>.",
    });
  });

  it("APP-6: refuses --address without a value instead of opening the default one", () => {
    expect(choose("--address")).toHaveProperty("error");
  });

  it("APP-6: names the settings file as the source of a wrong address", () => {
    writeFileSync(file, '{"address": "ftp://laptop"}');

    expect(choose()).toHaveProperty("error", expect.stringContaining(`address in ${file}`));
  });

  it.each([
    ["{", "Cannot read the settings file"],
    ["[]", "must hold a JSON object"],
    ["null", "must hold a JSON object"],
    ['{"address": 8460}', "must be a text"],
  ])("APP-6: refuses a settings file with %s", (content, text) => {
    writeFileSync(file, content);

    const chosen = choose();

    expect(chosen).toHaveProperty("error", expect.stringContaining(text));
    expect(chosen).toHaveProperty("error", expect.stringContaining(file));
  });

  it("APP-6: refuses a settings file it has no access to", () => {
    const denied = (): string => {
      throw Object.assign(new Error("EACCES: permission denied"), { code: "EACCES" });
    };

    expect(chooseAddress([], file, denied)).toEqual({
      error: `Cannot read the settings file ${file}: EACCES: permission denied`,
    });
  });
});
