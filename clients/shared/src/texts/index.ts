/// <reference types="vite/client" />
import { ENGLISH } from "./en";
import type { Translation } from "./phrase";
import { createTexts, type TextsOf } from "./texts";

export type Texts = TextsOf<typeof ENGLISH>;

const files = import.meta.glob<Translation>("./*.json", { eager: true, import: "default" });

/** Every translation by its language. A file `<language>.json` is all it takes to add one (`LANG-10`). */
export const TRANSLATIONS: ReadonlyMap<string, Translation> = new Map(
  Object.entries(files).map(([file, translation]) => [
    file.slice("./".length, -".json".length),
    translation,
  ]),
);

/**
 * The texts of the interface in `language`, in English when there is no translation. Numbers and dates are written as
 * in `locale`, and without one as the browser writes them.
 */
export function textsOf(language: string, locale?: string): Texts {
  const translation = TRANSLATIONS.get(language);
  return createTexts(ENGLISH, translation ? language : "en", translation, locale);
}

/**
 * The texts in the first of the `preferred` languages the client has, and in English when it has none of them
 * (`LANG-3`, `LANG-4`). Only the language is compared; the region decides how numbers and dates are written (`LANG-6`).
 */
export function preferredTexts(preferred: readonly string[]): Texts {
  for (const tag of preferred) {
    const language = languageOf(tag);
    if (language === "en" || (language !== undefined && TRANSLATIONS.has(language))) {
      return textsOf(language, tag);
    }
  }
  return textsOf("en", "en");
}

/** The language of a tag such as `ru-RU`; undefined for what is no tag, such as `C` of a system without a language. */
function languageOf(tag: string): string | undefined {
  try {
    return new Intl.Locale(tag).language;
  } catch {
    return undefined;
  }
}
