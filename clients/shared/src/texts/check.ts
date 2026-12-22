import { placesOf, type Counted, type EnglishTable, type Phrase, type Translation } from "./phrase";

/** Whole numbers that need every form a language has for them, the millions of French and Spanish too. */
const WHOLE_NUMBERS = [...Array(201).keys(), 1000, 1_000_000];

/** The forms the whole numbers of a language need: one and other in English; one, few and many in Russian. */
export function formsOf(language: string): Set<Intl.LDMLPluralRule> {
  const rules = new Intl.PluralRules(language);
  return new Set(WHOLE_NUMBERS.map((number) => rules.select(number)));
}

/**
 * What is wrong with a translation (`LANG-8`, `LANG-9`, `LANG-10`); the build fails unless this is empty. It compares
 * texts, places and forms. Whether the words mean the same is for people to say. The translation comes from a file,
 * so nothing is taken for granted about what it holds.
 */
export function problemsOf(
  table: EnglishTable,
  language: string,
  translation: Translation,
): string[] {
  const problems: string[] = [];
  for (const key of Object.keys(translation)) {
    if (!Object.hasOwn(table, key)) problems.push(`${key}: the client has no such text`);
  }
  for (const [key, english] of Object.entries(table)) {
    if (!Object.hasOwn(translation, key)) {
      problems.push(`${key}: not translated`);
      continue;
    }
    const translated: unknown = translation[key];
    if (typeof english === "object" && "decides" in english) {
      if (!isRecord(translated) || !("of" in translated) || !("text" in translated)) {
        problems.push(`${key}: needs "of", the English text it was made from, and "text"`);
        continue;
      }
      if (canonical(translated["of"]) !== canonical(english.decides)) {
        problems.push(`${key}: the English text has changed since it was translated`);
      }
      problems.push(...phraseProblems(key, english.decides, translated["text"], language));
    } else {
      problems.push(...phraseProblems(key, english, translated, language));
    }
  }
  return problems;
}

function phraseProblems(
  key: string,
  english: Phrase,
  translated: unknown,
  language: string,
): string[] {
  const allowed = numbersOf(english);
  const places = placesIn(english);
  const forms = formsOf(language);

  const check = (phrase: unknown, where: string, counted: readonly string[]): string[] => {
    if (typeof phrase === "string") {
      if (phrase.trim() === "") return [`${where}: empty`];
      const found = new Set(placesOf(phrase));
      // A form may say its number in words, such as "a line" for one.
      const missing = [...places].filter((name) => !found.has(name) && !counted.includes(name));
      const unknown = [...found].filter((name) => !places.has(name));
      return [
        ...missing.map((name) => `${where}: lacks {${name}}`),
        ...unknown.map((name) => `${where}: has {${name}}, which the English text does not`),
      ];
    }
    if (!isRecord(phrase) || typeof phrase["by"] !== "string") return [`${where}: not a phrase`];
    const { by, ...given } = phrase;
    if (!allowed.has(by as string) || counted.includes(by as string)) {
      return [`${where}: has forms by "${by as string}", which is not a number of this text`];
    }
    return [
      ...[...forms]
        .filter((form) => !Object.hasOwn(given, form))
        .map((form) => `${where}: lacks the form "${form}"`),
      ...Object.entries(given).flatMap(([form, inner]) =>
        forms.has(form as Intl.LDMLPluralRule)
          ? check(inner, `${where}.${form}`, [...counted, by as string])
          : [`${where}: has the form "${form}", which whole numbers do not need`],
      ),
    ];
  };

  const problems = check(translated, key, []);
  const used = numbersOf(translated);
  // A number the English text has forms for needs them in a language with more than one form.
  if (forms.size > 1) {
    for (const name of allowed) {
      if (!used.has(name)) problems.push(`${key}: has no forms by "${name}"`);
    }
  }
  return problems;
}

/** The numbers a phrase has forms by. */
function numbersOf(phrase: unknown): Set<string> {
  if (!isRecord(phrase)) return new Set();
  const { by, ...forms } = phrase as Partial<Counted>;
  return new Set([
    ...(typeof by === "string" ? [by] : []),
    ...Object.values(forms).flatMap((inner) => [...numbersOf(inner)]),
  ]);
}

/** Every place of a phrase, whichever form it is in. */
function placesIn(phrase: Phrase): Set<string> {
  if (typeof phrase === "string") return new Set(placesOf(phrase));
  return new Set(
    Object.entries(phrase).flatMap(([form, inner]) =>
      form === "by" ? [] : [...placesIn(inner as Phrase)],
    ),
  );
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** The same text for the same phrase, in whatever order its forms are written. */
function canonical(phrase: unknown): string {
  return JSON.stringify(phrase, (_key, value: unknown) =>
    isRecord(value)
      ? Object.fromEntries(Object.entries(value).sort(([a], [b]) => (a < b ? -1 : 1)))
      : value,
  );
}
