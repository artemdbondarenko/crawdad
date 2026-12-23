import type { Texts } from "@crawdad/shared";
import type { DictationEnd } from "./dictation";

/** The command that installs voice input; it is the same in every language. */
const INSTALL_COMMAND = "crawdad speech install";

/** What the line at the field says after a dictation; what went wrong is said for each case (`VOICE-13`). */
export function wordsFor(texts: Texts, end: DictationEnd): string {
  if (end.kind === "text") return texts.say("voice.check");
  if (end.kind === "deleted" || end.failure === "cancelled") return texts.say("voice.deleted");
  if (end.failure === "not_installed") {
    return texts.say("voice.failure.not_installed", { command: INSTALL_COMMAND });
  }
  return texts.say(`voice.failure.${end.failure}`);
}

/** Seconds as minutes and seconds, such as `0:12`. */
export function duration(seconds: number): string {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
}
