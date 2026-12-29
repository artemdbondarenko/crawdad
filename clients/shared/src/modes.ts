import type { Texts } from "./texts";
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

/** The properties of a mode in words (`UI-28`); what is not known counts as the worst. */
export function modeProperties(texts: Texts, mode: Mode): string[] {
  if (mode.unasked === null || mode.decides === null || mode.bounded_by === null) {
    return [texts.say("mode.unasked.anything")];
  }
  return [
    ...(mode.unasked.length === 0
      ? [texts.say("mode.unasked.nothing")]
      : mode.unasked.map((what) => texts.say(`mode.unasked.${what}`))),
    texts.say(`mode.decides.${mode.decides}`),
    texts.say(`mode.bounded_by.${mode.bounded_by}`),
  ];
}

/** The texts for what goes without asking besides reading, by `edit`, `change_command` and `outside`. */
const BRIEF = {
  "": "mode.brief.read",
  edit: "mode.brief.edit",
  change_command: "mode.brief.command",
  outside: "mode.brief.outside",
  "edit change_command": "mode.brief.edit_command",
  "edit outside": "mode.brief.edit_outside",
  "change_command outside": "mode.brief.command_outside",
  "edit change_command outside": "mode.brief.edit_command_outside",
} as const;

/**
 * What a mode allows, short enough for the list (`UI-28`): what goes without asking, where reading is named only
 * when it is all, and who decides the rest when it is not the owner. What is not known counts as the worst.
 */
export function modeBrief(texts: Texts, mode: Mode): string[] {
  const { unasked, decides } = mode;
  if (unasked === null || decides === null || mode.bounded_by === null) {
    return [texts.say("mode.unasked.anything")];
  }
  const more = (["edit", "change_command", "outside"] as const).filter((what) =>
    unasked.includes(what),
  );
  const key = more.join(" ") as keyof typeof BRIEF;
  return [
    texts.say(unasked.length === 0 ? "mode.unasked.nothing" : BRIEF[key]),
    ...(decides === "owner" ? [] : [texts.say(`mode.decides.${decides}`)]),
  ];
}

/**
 * The notice next to a mode in which the agent can read the device keys of clients on this computer (`UI-55`);
 * undefined when it cannot.
 */
export function keysNotice(texts: Texts, mode: Mode): string | undefined {
  return mode.hides_paths ? undefined : texts.say("mode.keys");
}

/** Why the owner cannot choose the mode (`UI-28`); undefined when they can. */
export function whyUnavailable(texts: Texts, mode: Mode): string | undefined {
  if (mode.available) return undefined;
  return mode.unavailable_because === undefined
    ? texts.say("mode.unavailable")
    : texts.say(`mode.unavailable.${mode.unavailable_because}`);
}

/** The lines of the warning before a free mode, those of the table of `UI-29` that apply. */
export function modeWarnings(texts: Texts, mode: Mode): string[] {
  const lines = [texts.say("mode.warning.hooks"), texts.say("mode.warning.goes_on")];
  const unasked = (what: "edit" | "change_command"): boolean =>
    mode.unasked === null || mode.unasked.includes(what);
  if (unasked("edit")) lines.push(texts.say("mode.warning.instructions"));
  const byModel = mode.decides === "model" || mode.decides === null;
  if (mode.bounded_by !== "os_sandbox" && (unasked("change_command") || byModel)) {
    lines.push(texts.say("mode.warning.crawdad"));
  }
  lines.push(texts.say("mode.warning.keys"));
  return lines;
}
