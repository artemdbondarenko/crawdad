import { describe, expect, it } from "vitest";
import { formsOf, problemsOf } from "./check";
import { ENGLISH } from "./en";
import { TRANSLATIONS } from "./index";
import type { EnglishTable, Phrase, Translation } from "./phrase";

describe("the translations of the client", () => {
  it.each([...TRANSLATIONS])("LANG-8, LANG-9: %s is complete", (language, translation) => {
    expect(problemsOf(ENGLISH, language, translation)).toEqual([]);
  });

  it("LANG-8: the English texts have the forms and places they need", () => {
    const phrases = Object.entries(ENGLISH as EnglishTable).map(
      ([key, phrase]): [string, Phrase] => [
        key,
        typeof phrase === "object" && "decides" in phrase ? phrase.decides : phrase,
      ],
    );
    const table = Object.fromEntries(phrases);
    expect(problemsOf(table, "en", table)).toEqual([]);
  });
});

describe("the check of a translation", () => {
  const lines = {
    by: "lines",
    one: "One line of {file}",
    other: "{lines} lines of {file}",
  };
  const russianLines = {
    by: "lines",
    one: "{lines} строка {file}",
    few: "{lines} строки {file}",
    many: "{lines} строк {file}",
  };
  const check = (english: EnglishTable[string], translated: unknown, language = "ru"): string[] =>
    problemsOf({ key: english }, language, { key: translated } as Translation);

  it("finds the forms a language needs for whole numbers", () => {
    expect([...formsOf("en")].sort()).toEqual(["one", "other"]);
    expect([...formsOf("ru")].sort()).toEqual(["few", "many", "one"]);
    expect([...formsOf("ja")]).toEqual(["other"]);
  });

  it("LANG-8: accepts a complete translation", () => {
    expect(check("From {a} to {b}", "До {b} от {a}")).toEqual([]);
    expect(check(lines, russianLines)).toEqual([]);
    expect(check(lines, "{file} の {lines} 行", "ja")).toEqual([]);
  });

  it("LANG-8: finds a text that is missing, empty or unknown", () => {
    expect(problemsOf({ a: "A" }, "ru", { b: "Б" })).toEqual([
      "b: the client has no such text",
      "a: not translated",
    ]);
    expect(check("A", " ")).toEqual(["key: empty"]);
    expect(check("A", 5)).toEqual(["key: not a phrase"]);
    expect(problemsOf({ toString: "A" }, "ru", {})).toEqual(["toString: not translated"]);
  });

  it("LANG-8: finds other places for values", () => {
    expect(check("From {a}", "От {b}")).toEqual([
      "key: lacks {a}",
      "key: has {b}, which the English text does not",
    ]);
    expect(check(lines, { ...russianLines, few: "{lines} строки" })).toEqual([
      "key.few: lacks {file}",
    ]);
  });

  it("LANG-8: finds a missing form, for each number", () => {
    const { by, one, many } = russianLines;
    const withoutFew = { by, one, many };
    expect(check(lines, withoutFew)).toEqual(['key: lacks the form "few"']);
    expect(check(lines, "{lines} строк {file}")).toEqual(['key: has no forms by "lines"']);
    expect(check(lines, { ...russianLines, other: "{lines} {file}" })).toEqual([
      'key: has the form "other", which whole numbers do not need',
    ]);
    expect(check(lines, { ...russianLines, by: "file" })).toEqual([
      'key: has forms by "file", which is not a number of this text',
      'key: has no forms by "lines"',
    ]);
    const two: Phrase = { by: "a", one: { ...lines }, other: { ...lines } };
    const problems = check(two, {
      by: "a",
      one: russianLines,
      few: withoutFew,
      many: russianLines,
    });
    expect(problems).toEqual(['key.few: lacks the form "few"']);
  });

  it("LANG-9: a text that decides names the English text it was made from", () => {
    const english = { decides: "Trust {folder}?" };
    const text = "Доверять {folder}?";
    expect(check(english, { of: "Trust {folder}?", text })).toEqual([]);
    expect(check(english, text)).toEqual([
      'key: needs "of", the English text it was made from, and "text"',
    ]);
    expect(check(english, { of: "Trust it?", text })).toEqual([
      "key: the English text has changed since it was translated",
    ]);
    expect(check(english, { of: "Trust {folder}?", text: "Доверять?" })).toEqual([
      "key: lacks {folder}",
    ]);
  });

  it("LANG-9: the order of the forms in the file does not matter", () => {
    const of = { other: lines.other, one: lines.one, by: "lines" };
    expect(check({ decides: lines }, { of, text: russianLines })).toEqual([]);
  });
});
