import { describe, expect, it } from "vitest";
import type { Mode } from "./index";
import { textsOf } from "./texts";
import {
  isFree,
  keysNotice,
  modeBrief,
  modeProperties,
  modeWarnings,
  whyUnavailable,
} from "./modes";

const english = textsOf("en");
const ASK: Mode = {
  id: "ask",
  label: "Ask",
  description: "Asks.",
  unasked: ["read_command"],
  decides: "owner",
  bounded_by: "os_sandbox",
  safe: true,
  hides_paths: true,
  available: true,
};
const UNKNOWN: Mode = { ...ASK, unasked: null, decides: null, bounded_by: null, safe: false };

const HOOKS = "Files the agent changes, and the hooks of the repository, may run without asking.";
const GOES_ON = "The agent goes on working while any client is open.";
const INSTRUCTIONS = "The agent changes the files of its own instructions without asking.";
const KEYS =
  "The agent cannot read the device keys of the browsers and of the app Crawdad knows; other browsers, copies of a profile, servers of tools and what you approve or run yourself are not covered.";
const CRAWDAD = "A command of the agent may pair a new device and change the files of Crawdad.";

describe("modes", () => {
  it.each<[string, Partial<Mode>, boolean]>([
    ["reads only and asks the owner", {}, false],
    ["nothing goes unasked", { unasked: [] }, false],
    ["edits", { unasked: ["read_command", "edit"] }, true],
    ["changing commands", { unasked: ["change_command"] }, true],
    ["outside", { unasked: ["outside"] }, true],
    ["a model decides", { decides: "model" }, true],
    ["nobody decides", { decides: "nobody" }, true],
    ["unasked is not known", { unasked: null }, true],
    ["who decides is not known", { decides: null }, true],
    ["what bounds it is not known", { bounded_by: null }, true],
  ])("UI-29, ADAPTER-31: %s", (_name, change, free) => {
    expect(isFree({ ...ASK, ...change })).toBe(free);
  });

  it("UI-28: the properties are told in words", () => {
    expect(
      modeProperties(english, { ...ASK, unasked: ["edit", "outside"], decides: "model" }),
    ).toEqual([
      "Goes without asking: changing files in the folder.",
      "Goes without asking: reaching outside the folder or the network.",
      "A model of the agent decides about everything else.",
      "A sandbox of the operating system holds the agent to this.",
    ]);
    expect(
      modeProperties(english, { ...ASK, unasked: [], decides: "nobody", bounded_by: "none" }),
    ).toEqual([
      "Nothing goes without asking.",
      "Nothing else is done.",
      "Nothing holds the agent to this.",
    ]);
  });

  it.each<[string, Partial<Mode>, string[]]>([
    ["nothing", { unasked: [] }, ["Nothing goes without asking."]],
    ["reading", {}, ["Only reading goes without asking."]],
    ["files", { unasked: ["edit", "read_command"] }, ["Changes files without asking."]],
    ["commands", { unasked: ["change_command"] }, ["Runs commands without asking."]],
    [
      "outside",
      { unasked: ["outside"] },
      ["Reaches outside the folder or the network without asking."],
    ],
    [
      "files and commands",
      { unasked: ["change_command", "edit"] },
      ["Changes files and runs commands without asking."],
    ],
    [
      "files and outside",
      { unasked: ["edit", "outside"] },
      ["Changes files and reaches outside the folder or the network without asking."],
    ],
    [
      "commands and outside",
      { unasked: ["change_command", "outside"] },
      ["Runs commands and reaches outside the folder or the network without asking."],
    ],
    [
      "everything",
      { unasked: ["edit", "read_command", "change_command", "outside"] },
      [
        "Changes files, runs commands and reaches outside the folder or the network without asking.",
      ],
    ],
    [
      "a model decides",
      { decides: "model" },
      ["Only reading goes without asking.", "A model of the agent decides about everything else."],
    ],
    ["not known", { bounded_by: null }, ["The agent may do anything without asking."]],
  ])("UI-28: the short line of a mode: %s", (_name, change, brief) => {
    expect(modeBrief(english, { ...ASK, ...change })).toEqual(brief);
  });

  it("UI-28: a mode that is not known may do anything", () => {
    expect(modeProperties(english, UNKNOWN)).toEqual(["The agent may do anything without asking."]);
    expect(modeProperties(english, { ...ASK, bounded_by: null })).toEqual([
      "The agent may do anything without asking.",
    ]);
  });

  it("UI-28: a mode that is not available says why", () => {
    const because = (reason: NonNullable<Mode["unavailable_because"]>) =>
      whyUnavailable(english, { ...ASK, available: false, unavailable_because: reason });

    expect(whyUnavailable(english, ASK)).toBeUndefined();
    expect(because("data_directory")).toContain("the data of Crawdad");
    expect(because("home_folder")).toContain("home folder");
    expect(because("keys_unprotected")).toBe(
      "Not available: this agent could read the device keys of browsers on this computer.",
    );
    expect(whyUnavailable(english, { ...ASK, available: false })).toBe("Not available.");
  });

  it.each<[string, Partial<Mode>, string[]]>([
    ["always two lines", { unasked: ["change_command"] }, []],
    ["edits go unasked", { unasked: ["edit"] }, [INSTRUCTIONS]],
    [
      "commands go unasked without a sandbox",
      { unasked: ["change_command"], bounded_by: "agent_rules" },
      [CRAWDAD],
    ],
    ["a model decides without a sandbox", { decides: "model", bounded_by: "none" }, [CRAWDAD]],
    ["a model decides in a sandbox", { decides: "model" }, []],
    ["outside goes unasked without a sandbox", { unasked: ["outside"], bounded_by: "none" }, []],
    [
      "nothing is known",
      { unasked: null, decides: null, bounded_by: null },
      [INSTRUCTIONS, CRAWDAD],
    ],
  ])("UI-29: the warning: %s", (_name, change, more) => {
    expect(modeWarnings(english, { ...ASK, ...change })).toEqual([HOOKS, GOES_ON, ...more, KEYS]);
  });

  it("UI-55: a notice only for a mode that does not hide the device keys", () => {
    expect(keysNotice(english, ASK)).toBeUndefined();
    expect(keysNotice(english, { ...ASK, hides_paths: false })).toBe(
      "This agent can read the device keys of browsers on this computer.",
    );
  });
});
