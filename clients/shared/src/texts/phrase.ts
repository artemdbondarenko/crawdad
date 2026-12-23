/**
 * A phrase of the interface: one text with named places for values, such as `{device}` (`LANG-14`), or, when the
 * words depend on a whole number, one phrase for each form of the language. `by` names the number; a phrase that
 * depends on two numbers has the forms of the second inside each form of the first.
 */
export type Phrase = string | Counted;

export interface Counted {
  readonly by: string;
  readonly zero?: Phrase;
  readonly one?: Phrase;
  readonly two?: Phrase;
  readonly few?: Phrase;
  readonly many?: Phrase;
  readonly other?: Phrase;
}

/**
 * An English phrase by which the owner allows or trusts something. Its translation holds the English text it was
 * made from, so that a changed warning cannot keep an old translation (`LANG-9`).
 */
export interface Deciding {
  readonly decides: Phrase;
}

/** The translation of a {@link Deciding} phrase: `of` is the English one it was made from. */
export interface DecidingTranslation {
  readonly of: Phrase;
  readonly text: Phrase;
}

export type EnglishTable = Readonly<Record<string, Phrase | Deciding>>;
export type Translation = Readonly<Record<string, Phrase | DecidingTranslation>>;

/** What a place of a phrase is filled with. A number is an amount; a port or a version is passed as a string. */
export type Value = string | number;

type Places<T extends string> = T extends `${string}{${infer Name}}${infer Rest}`
  ? Name | Places<Rest>
  : never;

type Forms<P> = P extends { readonly by: string } ? P[Exclude<keyof P, "by">] : never;

/** A phrase and what is inside it, down to the forms of a second number. */
type Parts<P> = P extends { readonly decides: infer Q }
  ? Q | Forms<Q> | Forms<Forms<Q>>
  : P | Forms<P> | Forms<Forms<P>>;

type NumberIn<Part> = Part extends { readonly by: infer Name extends string } ? Name : never;
type NumbersOf<P> = NumberIn<Parts<P>>;
type Names<P> = Places<Extract<Parts<P>, string>>;

/**
 * The values a phrase needs, by name; the compiler finds a call that lacks one. `T` is what a value may be besides
 * text and numbers.
 */
export type Values<P, T = never> = Readonly<
  Record<NumbersOf<P>, number> & Record<Exclude<Names<P>, NumbersOf<P>>, Value | T>
>;

/** Nothing for a phrase without places, so that a plain label needs no empty object. */
export type ValuesArgument<P> = [NumbersOf<P> | Names<P>] extends [never] ? [] : [Values<P>];

const PLACE = /\{([^{}]*)\}/g;

/** The names of the places in one text. */
export function placesOf(text: string): string[] {
  return Array.from(text.matchAll(PLACE), ([, name = ""]) => name);
}

/**
 * The parts of a text in order: its own words, and what `write` puts into each place. It goes over the text once, so a
 * place inside a value stays text (`LANG-11`).
 */
export function fillPlaces<T>(
  text: string,
  write: (name: string) => string | T | undefined,
): (string | T)[] {
  const parts: (string | T)[] = [];
  let from = 0;
  for (const place of text.matchAll(PLACE)) {
    parts.push(text.slice(from, place.index), write(place[1] ?? "") ?? place[0]);
    from = place.index + place[0].length;
  }
  parts.push(text.slice(from));
  return parts.filter((part) => part !== "");
}
