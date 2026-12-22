import { ENGLISH } from "./en";
import type { Texts } from "./index";
import type { Phrase, Translation } from "./phrase";
import { createTexts } from "./texts";

/**
 * A language for tests: the English texts, each in brackets as `⟦New chat⟧`. A word on the page outside of the
 * brackets was not taken from the table, and a phrase with brackets inside was put together from pieces.
 */
export function bracketedTexts(): Texts {
  const table: Translation = Object.fromEntries(
    Object.entries(ENGLISH as Translation).map(([key, phrase]) => [
      key,
      bracketed(
        typeof phrase === "object" && "decides" in phrase ? (phrase.decides as Phrase) : phrase,
      ),
    ]),
  );
  return createTexts(ENGLISH, "en", table, "en");
}

function bracketed(phrase: unknown): Phrase {
  if (typeof phrase === "string") return `⟦${phrase}⟧`;
  const { by, ...forms } = phrase as { by: string };
  return {
    by,
    ...Object.fromEntries(Object.entries(forms).map(([form, inner]) => [form, bracketed(inner)])),
  };
}
