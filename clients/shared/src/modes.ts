import type { Mode } from "./generated/protocol";

/**
 * Whether something goes without the owner that could change anything, or it is not known
 * (`ADAPTER-31`): the owner confirms such a mode before the client sends it (`UI-29`).
 */
export function isFree(mode: Mode): boolean {
  return (
    mode.unasked === null ||
    mode.bounded_by === null ||
    mode.decides !== "owner" ||
    mode.unasked.some((what) => what !== "read_command")
  );
}

const UNASKED: Record<NonNullable<Mode["unasked"]>[number], string> = {
  edit: "changing files in the folder",
  read_command: "commands that only read",
  change_command: "commands that change something",
  outside: "reaching outside the folder or the network",
};

const DECIDES: Record<NonNullable<Mode["decides"]>, string> = {
  owner: "You decide about everything else.",
  model: "A model of the agent decides about everything else.",
  nobody: "Nothing else is done.",
};

const BOUNDED_BY: Record<NonNullable<Mode["bounded_by"]>, string> = {
  os_sandbox: "A sandbox of the operating system holds the agent to this.",
  agent_rules: "Only the agent's own rules hold it to this.",
  none: "Nothing holds the agent to this.",
};

/** The properties of a mode in words (`UI-28`); what is not known counts as the worst. */
export function modeProperties(mode: Mode): string[] {
  if (mode.unasked === null || mode.decides === null || mode.bounded_by === null) {
    return ["The agent may do anything without asking."];
  }
  const unasked = mode.unasked.map((what) => UNASKED[what]);
  return [
    unasked.length === 0
      ? "Nothing goes without asking."
      : `Goes without asking: ${unasked.join(", ")}.`,
    DECIDES[mode.decides],
    BOUNDED_BY[mode.bounded_by],
  ];
}

const UNAVAILABLE: Record<NonNullable<Mode["unavailable_because"]>, string> = {
  data_directory: "Not available: the working folder holds the data of Crawdad.",
  home_folder: "Not available: the working folder is or holds your home folder.",
  keys_unprotected:
    "Not available: this agent could read the device keys of browsers on this computer.",
};

/**
 * The notice next to a mode in which the agent can read the device keys of clients on this computer (`UI-55`);
 * undefined when it cannot.
 */
export function keysNotice(mode: Mode): string | undefined {
  return mode.hides_paths
    ? undefined
    : "This agent can read the device keys of browsers on this computer.";
}

/** Why the owner cannot choose the mode (`UI-28`); undefined when they can. */
export function whyUnavailable(mode: Mode): string | undefined {
  if (mode.available) return undefined;
  return mode.unavailable_because === undefined
    ? "Not available."
    : UNAVAILABLE[mode.unavailable_because];
}

/** The lines of the warning before a free mode, those of the table of `UI-29` that apply. */
export function modeWarnings(mode: Mode): string[] {
  const lines = [
    "Files the agent changes, and the hooks of the repository, may run without asking.",
    "The agent goes on working while any client is open.",
  ];
  const unasked = (what: "edit" | "change_command"): boolean =>
    mode.unasked === null || mode.unasked.includes(what);
  if (unasked("edit")) {
    lines.push("The agent changes the files of its own instructions without asking.");
  }
  const byModel = mode.decides === "model" || mode.decides === null;
  if (mode.bounded_by !== "os_sandbox" && (unasked("change_command") || byModel)) {
    lines.push("A command of the agent may pair a new device and change the files of Crawdad.");
  }
  lines.push(
    "The agent cannot read the device keys of the browsers and of the app Crawdad knows; other browsers, copies of a profile, servers of tools and what you approve or run yourself are not covered.",
  );
  return lines;
}
