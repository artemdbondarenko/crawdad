import {
  fillPlaces,
  type Counted,
  type EnglishTable,
  type Phrase,
  type Translation,
  type Value,
  type Values,
  type ValuesArgument,
} from "./phrase";

/** The texts of the interface in one language. Everything a widget says comes from here. */
export interface TextsOf<Table extends EnglishTable> {
  /** The language, as in the attribute `lang`. */
  readonly language: string;
  /** The phrase of `key` with its values. A value stays text and is never read as a part of the phrase. */
  say<Key extends keyof Table & string>(key: Key, ...values: ValuesArgument<Table[Key]>): string;
  /**
   * The same phrase in parts, for values that are more than text, such as elements of the page: the words between them,
   * and each value in the place the language gives it.
   */
  compose<Key extends keyof Table & string, T extends object>(
    key: Key,
    values: Values<Table[Key], T>,
  ): (string | T)[];
  /** An amount without words, as the locale writes it (`LANG-6`). */
  number(amount: number): string;
  /** The order of two titles in this language, with numbers by their value (`LANG-6`). */
  compare(a: string, b: string): number;
  /** A date with its time, short, as the locale writes it (`LANG-6`). */
  dateTime(at: Date): string;
  /** A time of the day with its seconds, as the locale writes it (`LANG-6`). */
  time(at: Date): string;
  /** A day without a time, such as `2026-12-20`, as the locale writes it, the same in every time zone (`LANG-6`). */
  day(day: string): string;
}

/** How to write numbers and dates; the browser's own way when it is not given. */
type Locale = string | undefined;

/** The texts of `table`, in the words of `translation` when there is one. */
export function createTexts<Table extends EnglishTable>(
  table: Table,
  language: string,
  translation?: Translation,
  locale?: Locale,
): TextsOf<Table> {
  const numbers = new Intl.NumberFormat(locale);
  const titles = new Intl.Collator(locale ?? language, { numeric: true });
  const plural = new Intl.PluralRules(language);
  const dateTimes = new Intl.DateTimeFormat(locale, { dateStyle: "short", timeStyle: "short" });
  const days = new Intl.DateTimeFormat(locale, { dateStyle: "long", timeZone: "UTC" });
  const times = new Intl.DateTimeFormat(locale, { timeStyle: "medium" });

  const textOf = (phrase: Phrase, values: Readonly<Record<string, unknown>>): string => {
    let at = phrase;
    while (typeof at !== "string") at = form(at, plural.select(Number(values[at.by])));
    return at;
  };

  const partsOf = <T extends object>(
    key: string,
    values: Readonly<Record<string, Value | T>>,
  ): (string | T)[] =>
    fillPlaces<T>(textOf(phraseOf(table, key, translation), values), (name) => {
      if (!Object.hasOwn(values, name)) return undefined;
      const value = values[name];
      return typeof value === "number" ? numbers.format(value) : value;
    });

  return {
    language,
    say: (key, ...[given]) => partsOf<never>(key, given ?? {}).join(""),
    compose: (key, values) => partsOf(key, values),
    number: (amount) => numbers.format(amount),
    compare: (a, b) => titles.compare(a, b),
    dateTime: (at) => dateTimes.format(at),
    time: (at) => times.format(at),
    day: (day) => days.format(new Date(`${day}T00:00:00Z`)),
  };
}

function phraseOf(table: EnglishTable, key: string, translation: Translation | undefined): Phrase {
  const translated = translation?.[key];
  if (translated !== undefined) {
    return typeof translated === "object" && "of" in translated ? translated.text : translated;
  }
  const english = table[key] ?? "";
  return typeof english === "object" && "decides" in english ? english.decides : english;
}

/** The form for a number; the build makes sure that a language has every form its whole numbers need. */
function form(phrase: Counted, category: Intl.LDMLPluralRule): Phrase {
  return phrase[category] ?? phrase.other ?? "";
}
