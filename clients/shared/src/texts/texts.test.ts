import { describe, expect, expectTypeOf, it } from "vitest";
import { ENGLISH } from "./en";
import { preferredTexts, textsOf, TRANSLATIONS } from "./index";
import type { EnglishTable, Translation } from "./phrase";
import { bracketedTexts } from "./test-language";
import { createTexts } from "./texts";

const TABLE = {
  plain: "Hello",
  name: "Paired {device} from {address}",
  size: {
    by: "lines",
    one: {
      by: "characters",
      one: "{lines} line, {characters} character",
      other: "{lines} line, {characters} characters",
    },
    other: {
      by: "characters",
      one: "{lines} lines, {characters} character",
      other: "{lines} lines, {characters} characters",
    },
  },
  trust: { decides: "Trust {folder}?" },
} as const satisfies EnglishTable;

const RUSSIAN: Translation = {
  plain: "Привет",
  name: "С адреса {address} сопряжено {device}",
  size: {
    by: "lines",
    one: "{lines} строка, знаков: {characters}",
    few: "{lines} строки, знаков: {characters}",
    many: "{lines} строк, знаков: {characters}",
  },
  trust: { of: "Trust {folder}?", text: "Доверять {folder}?" },
};

const english = createTexts(TABLE, "en", undefined, "en-US");
const russian = createTexts(TABLE, "ru", RUSSIAN, "ru-RU");
/** The spaces of a number or a date differ between versions of the platform. */
const plainSpaces = (text: string): string => text.replace(/\s/g, " ");

describe("the texts of a language", () => {
  it("LANG-14: a translation puts the values in its own order", () => {
    const values = { device: "Phone", address: "10.0.0.2" };
    expect(english.say("name", values)).toBe("Paired Phone from 10.0.0.2");
    expect(russian.say("name", values)).toBe("С адреса 10.0.0.2 сопряжено Phone");
  });

  it("LANG-14: a phrase has the forms of each of its numbers", () => {
    expect(english.say("size", { lines: 1, characters: 2 })).toBe("1 line, 2 characters");
    expect(english.say("size", { lines: 2, characters: 1 })).toBe("2 lines, 1 character");
    expect(russian.say("size", { lines: 21, characters: 5 })).toBe("21 строка, знаков: 5");
    expect(russian.say("size", { lines: 2, characters: 5 })).toBe("2 строки, знаков: 5");
    expect(russian.say("size", { lines: 11, characters: 5 })).toBe("11 строк, знаков: 5");
  });

  it("S-LANG-6: numbers and dates are written as in the locale", () => {
    const values = { lines: 2, characters: 12345 };
    expect(english.say("size", values)).toBe("2 lines, 12,345 characters");
    expect(plainSpaces(russian.say("size", values))).toBe("2 строки, знаков: 12 345");
    const at = new Date(2026, 11, 22, 23, 5, 7);
    expect(plainSpaces(english.dateTime(at))).toBe("12/22/26, 11:05 PM");
    expect(plainSpaces(russian.dateTime(at))).toBe("22.12.2026, 23:05");
    expect(plainSpaces(english.time(at))).toBe("11:05:07 PM");
    expect(plainSpaces(russian.time(at))).toBe("23:05:07");
  });

  it("LANG-6: a day is the same day in every time zone", () => {
    expect(textsOf("ru", "ru-RU").day("2026-12-20")).toBe("20 декабря 2026 г.");
    expect(textsOf("en", "en-US").day("2026-12-20")).toBe("December 20, 2026");
  });

  it("LANG-6: titles are in the order of the language, with numbers by their value", () => {
    const titles = ["чат 10", "alpha", "чат 2", "ёлка", "яма", "еда"];
    expect([...titles].sort(russian.compare)).toEqual([
      "еда",
      "ёлка",
      "чат 2",
      "чат 10",
      "яма",
      "alpha",
    ]);
    expect(["b 10", "б", "b 9"].sort(english.compare)).toEqual(["b 9", "b 10", "б"]);
  });

  it("LANG-6: an amount without words is written as in the locale", () => {
    expect(english.number(12345)).toBe("12,345");
    expect(plainSpaces(russian.number(12345))).toBe("12 345");
  });

  it("LANG-6: a number that is a name is passed as text and stays as it is", () => {
    expect(english.say("name", { device: "Phone", address: "port 18080" })).toContain("18080");
  });

  it("LANG-11: a value is not read as a part of the phrase", () => {
    const values = { device: "{address} $& $1", address: "{device}" };
    expect(english.say("name", values)).toBe("Paired {address} $& $1 from {device}");
  });

  it("LANG-14: a phrase in parts keeps a value that is more than text, in the place of the language", () => {
    const device = { name: "Phone" };
    const values = { device, address: "{device}" };
    expect(english.compose("name", values)).toEqual(["Paired ", device, " from ", "{device}"]);
    expect(russian.compose("name", values)).toEqual([
      "С адреса ",
      "{device}",
      " сопряжено ",
      device,
    ]);
  });

  it("LANG-9: a phrase that decides is said like any other", () => {
    expect(english.say("trust", { folder: "/a" })).toBe("Trust /a?");
    expect(russian.say("trust", { folder: "/a" })).toBe("Доверять /a?");
  });

  it("the compiler knows the values of a phrase", () => {
    expectTypeOf(english.say<"plain">).parameters.toEqualTypeOf<["plain"]>();
    expectTypeOf(english.say<"size">)
      .parameter(1)
      .toEqualTypeOf<Readonly<{ lines: number; characters: number }>>();
    // @ts-expect-error -- a value is missing
    english.say("name", { device: "Phone" });
    // @ts-expect-error -- the forms go by a number
    english.say("size", { lines: "2", characters: 1 });
  });
});

describe("the languages of the client", () => {
  it("LANG-1: has the Russian texts, and English for a language it does not have", () => {
    expect([...TRANSLATIONS.keys()]).toContain("ru");
    expect(textsOf("ru").say("chat.new")).toBe("Новый чат");
    expect(textsOf("ru").language).toBe("ru");
    const unknown = textsOf("xx");
    expect([unknown.language, unknown.say("chat.new")]).toEqual(["en", ENGLISH["chat.new"]]);
  });

  it("the language for tests puts every text in brackets", () => {
    const texts = bracketedTexts();
    expect(texts.say("chat.new")).toBe("⟦New chat⟧");
    expect(texts.say("title.microphone-on", { title: "A" })).toBe("⟦🎤 Microphone on – A⟧");
  });
});

describe("the language of the client", () => {
  it.each([
    [["ru-RU", "en-US"], "ru"],
    [["ru"], "ru"],
    [["en-GB", "ru"], "en"],
    [["de"], "en"],
    [["de", "ru"], "ru"],
    [["de-DE", "en-US", "ru"], "en"],
    [["ru-Latn-RU"], "ru"],
    [["RU-ru"], "ru"],
    [["C", "ru"], "ru"],
    [["", "en_US"], "en"],
    [[], "en"],
  ])("LANG-3, LANG-4: %j is %s", (preferred, language) => {
    expect(preferredTexts(preferred).language).toBe(language);
  });

  it("LANG-6: numbers and dates are written for the region of the chosen language", () => {
    const day = "2026-12-20";
    expect(preferredTexts(["de-DE", "en-GB"]).day(day)).toBe("20 December 2026");
    expect(preferredTexts(["en-US"]).day(day)).toBe("December 20, 2026");
    expect(preferredTexts(["de-DE"]).number(12345)).toBe("12,345");
    expect(plainSpaces(preferredTexts(["ru"]).number(12345))).toBe("12 345");
  });
});
