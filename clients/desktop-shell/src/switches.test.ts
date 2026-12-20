import { describe, expect, it } from "vitest";
import { refusedSwitch } from "./switches.ts";

describe("refusedSwitch", () => {
  it.each([
    ["--remote-debugging-port=9222", "opens a debugging port"],
    ["--remote-debugging-port", "opens a debugging port"],
    ["--remote-debugging-pipe", "opens a debugging port"],
    ["--inspect=0", "opens a debugging port"],
    ["--no-sandbox", "turns off the sandbox"],
    ["--disable-web-security", "turns off the rules between sites"],
    ["--ignore-certificate-errors", "turns off the check of certificates"],
    ["--ignore-certificate-errors-spki-list=ab", "turns off the check of certificates"],
    ["--host-resolver-rules=MAP * 127.0.0.1", "sends names to other addresses"],
    ["--host-rules=MAP * 127.0.0.1", "sends names to other addresses"],
    ["--proxy-server=127.0.0.1:1", "sends names to other addresses"],
  ])("APP-16: refuses %s", (arg, effect) => {
    expect(refusedSwitch(["--address", "https://laptop", arg], false)).toContain(effect);
  });

  it("APP-16: names the option", () => {
    expect(refusedSwitch(["--no-sandbox"], false)).toBe(
      "Crawdad does not start with the option --no-sandbox: it turns off the sandbox.",
    );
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
    expect(refusedSwitch(["--inspect=0", "--no-sandbox"], true)).toContain("the sandbox");
    expect(refusedSwitch(["--ignore-certificate-errors"], true)).toBeDefined();
  });
});
