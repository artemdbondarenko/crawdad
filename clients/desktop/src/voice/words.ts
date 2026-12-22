import type { DictationEnd } from "./dictation";

type Failure = Extract<DictationEnd, { kind: "failure" }>["failure"];

const DELETED = "The recording was deleted.";

/** What went wrong, each case in its own words (`VOICE-13`). */
const FAILURES: Record<Failure, string> = {
  missing: "There is no microphone on this device.",
  refused: "The microphone is not allowed. Allow it for this page and press the button again.",
  no_access:
    "The browser gives no microphone to a page at this address. Open Crawdad over https, or on the service machine itself.",
  unusable: "The microphone is there but cannot be used. Another program may be using it.",
  not_installed:
    "Voice input is not installed. Run this command on the service machine: crawdad speech install",
  busy: "Another recording of this device is not finished, or the service is busy. Try again in a moment.",
  failed: "The speech could not be recognized. Try again.",
  invalid: "The service did not accept the recording. Try again.",
  silence: "No speech was heard.",
  offline: "The service did not answer. Try again when the connection is back.",
  forbidden: "The service does not take recordings from this page.",
  not_paired: "This device is no longer paired.",
  cancelled: DELETED,
};

/** What the line at the field says after a dictation. */
export function wordsFor(end: DictationEnd): string {
  if (end.kind === "text") return "Check the text before you send it.";
  return end.kind === "deleted" ? DELETED : FAILURES[end.failure];
}

/** Seconds as minutes and seconds, such as `0:12`. */
export function duration(seconds: number): string {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
}
