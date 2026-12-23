import type { Texts } from "@crawdad/shared/texts";
import type { Failure } from "./failure.ts";
import type { AddressError } from "./settings.ts";
import type { RefusedSwitch } from "./switches.ts";

const FIELD = "address";

/** Why there is no address to open (APP-6), one sentence in each paragraph. */
export function addressWords(texts: Texts, error: AddressError): string[] {
  switch (error.kind) {
    case "unreadable":
      return [texts.say("app.settings.unreadable", { file: error.file, error: error.error })];
    case "not_object":
      return [texts.say("app.settings.not_object", { file: error.file })];
    case "not_text":
      return [texts.say("app.settings.not_text", { field: FIELD, file: error.file })];
    case "address": {
      const { address, file, problem } = error;
      return [
        file === undefined
          ? texts.say("app.address.argument", { address, argument: "--address" })
          : texts.say("app.address.file", { address, field: FIELD, file }),
        texts.say(`app.address.${problem}`),
        texts.say("app.address.use"),
      ];
    }
  }
}

/** Why the page is not open, and what comes next (APP-7 to APP-10). */
export function failureWords(texts: Texts, { reason, error, retry }: Failure): string[] {
  return [
    reasonWords(texts, reason, error),
    texts.say(retry ? "app.keeps_trying" : "app.start_again"),
  ];
}

function reasonWords(texts: Texts, reason: Failure["reason"], error: string | undefined): string {
  if (reason === "certificate") return texts.say("app.failure.certificate", { error: error ?? "" });
  if (reason === "unreachable" && error !== undefined) {
    return texts.say("app.failure.unreachable_error", { error });
  }
  return texts.say(`app.failure.${reason}`);
}

/** Why the app does not start with an option (APP-16). */
export function refusedWords(texts: Texts, { option, effect }: RefusedSwitch): string {
  return texts.say(`app.refused.${effect}`, { option });
}
