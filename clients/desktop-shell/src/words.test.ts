import { bracketedTexts } from "@crawdad/shared/test-language";
import { textsOf } from "@crawdad/shared/texts";
import { describe, expect, it } from "vitest";
import type { AddressProblem } from "./address.ts";
import type { Failure } from "./failure.ts";
import type { AddressError } from "./settings.ts";
import type { Effect } from "./switches.ts";
import { addressWords, failureWords, refusedWords } from "./words.ts";

const english = textsOf("en");
const file = "/home/me/settings.json";
const problems: AddressProblem[] = [
  "http_not_local",
  "invalid",
  "more_after_port",
  "not_web",
  "user",
];

describe("addressWords", () => {
  it("APP-6: names the source of a wrong address, what is wrong and what to use", () => {
    const wrong = { kind: "address", address: "http://{file}", problem: "http_not_local" } as const;

    expect(addressWords(english, wrong)).toEqual([
      'The address "http://{file}" from the argument --address cannot be used.',
      "Over http only 127.0.0.1 with a port is allowed.",
      "Use http://127.0.0.1:<port> or https://<name>:<port>.",
    ]);
    expect(addressWords(english, { ...wrong, file })[0]).toBe(
      `The address "http://{file}" from the field address in ${file} cannot be used.`,
    );
  });

  it("LANG-4, LANG-14: every sentence is one phrase of the table", () => {
    const errors: AddressError[] = [
      { kind: "unreadable", file, error: "EACCES" },
      { kind: "not_object", file },
      { kind: "not_text", file },
      ...problems.map((problem): AddressError => ({ kind: "address", address: "a", problem })),
    ];
    for (const text of errors.flatMap((error) => addressWords(bracketedTexts(), error))) {
      expect(text).toMatch(/^⟦.+⟧$/);
    }
  });
});

describe("failureWords", () => {
  it("APP-7: names the error of the engine, and leaves it out when the app stopped the request", () => {
    expect(
      failureWords(english, { reason: "unreachable", error: "ERR_TIMED_OUT", retry: true }),
    ).toEqual(["The service cannot be reached (ERR_TIMED_OUT).", "Crawdad keeps trying."]);
    expect(failureWords(english, { reason: "unreachable", retry: true })[0]).toBe(
      "The service cannot be reached.",
    );
  });

  it("APP-8, APP-9, LANG-14: every reason is one phrase of the table", () => {
    const reasons: Failure["reason"][] = [
      "leads_away",
      "certificate",
      "other_user",
      "unknown_user",
      "unreachable",
    ];
    for (const reason of reasons) {
      for (const retry of [true, false]) {
        for (const text of failureWords(bracketedTexts(), { reason, error: "ERR", retry })) {
          expect(text).toMatch(/^⟦[^⟦⟧]+⟧$/);
        }
      }
    }
  });
});

describe("refusedWords", () => {
  it("APP-16: names the option and what it would do", () => {
    expect(refusedWords(english, { option: "--no-sandbox", effect: "sandbox" })).toBe(
      "Crawdad does not start with the option --no-sandbox: it turns off the sandbox.",
    );
  });

  it("APP-16, LANG-14: every reason is one phrase of the table", () => {
    const effects: Effect[] = ["debugging", "sandbox", "sites", "certificates", "names"];
    for (const effect of effects) {
      expect(refusedWords(bracketedTexts(), { option: "--a", effect })).toMatch(/^⟦[^⟦⟧]+--a.+⟧$/);
    }
  });
});
