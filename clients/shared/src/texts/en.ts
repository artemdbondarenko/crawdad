import type { EnglishTable } from "./phrase";

/**
 * Every text of the interface in English. The keys and the places for values are defined here; a translation is a
 * file `<language>.json` next to this one with the same keys. A phrase is never put together from pieces
 * (`LANG-14`). A phrase by which the owner allows or trusts something is written as `{ decides: "…" }` (`LANG-9`).
 */
export const ENGLISH = {
  "chat.new": "New chat",
  "composer.answer_question": "Answer the question above first",
  "composer.answering": "The agent is answering…",
  "composer.message": "Message",
  "composer.send": "Send",
  "composer.stop": "Stop",
  "more-below": "More below ↓",
  "status.connecting": "Connecting…",
  "status.connected": "Connected",
  "status.lost": "Connection lost",
  "status.unpaired": "This device is not paired",
  "status.revoked": "This device was unpaired",
  "status.wrong_address": "Open this page at the address Crawdad prints when it starts",
  "title.microphone-on": "🎤 Microphone on – {title}",
  "voice.button.dictate": "Dictate",
  "voice.button.finish": "Finish the recording",
  "voice.button.turn_off": "Turn the microphone off",
  "voice.cancel": "Cancel",
  "voice.check": "Check the text before you send it.",
  "voice.deleted": "The recording was deleted.",
  "voice.ending": {
    by: "seconds",
    one: "Microphone on, ends in less than {seconds} second",
    other: "Microphone on, ends in less than {seconds} seconds",
  },
  "voice.failure.busy":
    "Another recording of this device is not finished, or the service is busy. Try again in a moment.",
  "voice.failure.failed": "The speech could not be recognized. Try again.",
  "voice.failure.forbidden": "The service does not take recordings from this page.",
  "voice.failure.invalid": "The service did not accept the recording. Try again.",
  "voice.failure.missing": "There is no microphone on this device.",
  "voice.failure.no_access":
    "The browser gives no microphone to a page at this address. Open Crawdad over https, or on the service machine itself.",
  "voice.failure.not_installed":
    "Voice input is not installed. Run this command on the service machine: {command}",
  "voice.failure.not_paired": "This device is no longer paired.",
  "voice.failure.offline": "The service did not answer. Try again when the connection is back.",
  "voice.failure.refused":
    "The microphone is not allowed. Allow it for this page and press the button again.",
  "voice.failure.silence": "No speech was heard.",
  "voice.failure.unusable":
    "The microphone is there but cannot be used. Another program may be using it.",
  "voice.recognizing": "Recognizing…",
  "voice.recording": "Microphone on",
  "voice.silent": "Microphone on, but silent. Is it muted?",
  "voice.starting": "Turning the microphone on…",
  "voice.waiting": "Microphone on. Wait for the signal…",
} as const satisfies EnglishTable;
