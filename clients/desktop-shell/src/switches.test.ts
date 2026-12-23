import { describe, expect, it } from "vitest";
import { refusedSwitch } from "./switches.ts";

describe("refusedSwitch", () => {
  it.each([
    ["--remote-debugging-port=9222", "debugging"],
    ["--remote-debugging-port", "debugging"],
    ["--remote-debugging-pipe", "debugging"],
    ["--inspect=0", "debugging"],
    ["--no-sandbox", "sandbox"],
    ["--disable-web-security", "sites"],
    ["--ignore-certificate-errors", "certificates"],
    ["--ignore-certificate-errors-spki-list=ab", "certificates"],
    ["--host-resolver-rules=MAP * 127.0.0.1", "names"],
    ["--host-rules=MAP * 127.0.0.1", "names"],
    ["--proxy-server=127.0.0.1:1", "names"],
  ])("APP-16: refuses %s", (arg, effect) => {
    expect(refusedSwitch(["--address", "https://laptop", arg], false)).toHaveProperty(
      "effect",
      effect,
    );
  });

  it("APP-16: names the option", () => {
    expect(refusedSwitch(["--no-sandbox"], false)).toEqual({
      option: "--no-sandbox",
      effect: "sandbox",
    });
  });

  it.each(["-no-sandbox", "/no-sandbox", "--No-Sandbox"])(
    "APP-16: knows the option written as %s",
    (arg) => {
      expect(refusedSwitch([arg], false)).toBeDefined();
    },
  );

  it("APP-16: starts with its own argument and with options that weaken nothing", () => {
    const args = ["--address", "https://no-sandbox", "--ozone-platform=x11", "--user-data-dir=/x"];

    expect(refusedSwitch(args, false)).toBeUndefined();
    expect(refusedSwitch([], false)).toBeUndefined();
  });

  it("APP-16: lets the test build be driven by tools, and nothing more", () => {
    expect(refusedSwitch(["--inspect=0", "--remote-debugging-port=0"], true)).toBeUndefined();
    expect(refusedSwitch(["--inspect=0", "--no-sandbox"], true)).toHaveProperty(
      "effect",
      "sandbox",
    );
    expect(refusedSwitch(["--ignore-certificate-errors"], true)).toBeDefined();
  });
});
