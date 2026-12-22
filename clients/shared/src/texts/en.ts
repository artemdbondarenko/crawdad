import type { EnglishTable } from "./phrase";

/**
 * Every text of the interface in English. The keys and the places for values are defined here; a translation is a
 * file `<language>.json` next to this one with the same keys. A phrase is never put together from pieces
 * (`LANG-14`). A phrase by which the owner allows or trusts something is written as `{ decides: "…" }` (`LANG-9`).
 */
export const ENGLISH = {
  "chat.new": "New chat",
  "more-below": "More below ↓",
  "status.connecting": "Connecting…",
  "status.connected": "Connected",
  "status.lost": "Connection lost",
  "status.unpaired": "This device is not paired",
  "status.revoked": "This device was unpaired",
  "status.wrong_address": "Open this page at the address Crawdad prints when it starts",
  "title.microphone-on": "🎤 Microphone on – {title}",
} as const satisfies EnglishTable;
