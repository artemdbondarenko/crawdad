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
