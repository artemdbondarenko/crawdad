import { describe, expect, it } from "vitest";
import { textsOf, type Texts } from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { ButtonGuard } from "../widgets/guard";
import type { DictationEnd, DictationState } from "./dictation";
import { VoiceLine } from "./voice-line";

const recording = { phase: "recording", seconds: 12, ending: false, silent: false } as const;

function line(texts: Texts, state: DictationState, end?: DictationEnd): string | null {
  const shown = new VoiceLine(document, texts, new ButtonGuard(window), () => {});
  shown.show(state, end);
  return shown.element.textContent;
}

describe("the line about a dictation", () => {
  it("LANG-1, LANG-14: takes every word from the table", () => {
    const failures = [
      "missing",
      "refused",
      "no_access",
      "unusable",
      "not_installed",
      "busy",
      "failed",
      "invalid",
      "silence",
      "offline",
      "forbidden",
      "not_paired",
      "cancelled",
    ] as const;
    const shown = [
      line(bracketedTexts(), { phase: "starting" }),
      line(bracketedTexts(), { phase: "waiting" }),
      line(bracketedTexts(), recording),
      line(bracketedTexts(), { ...recording, silent: true }),
      line(bracketedTexts(), { ...recording, ending: true }),
      line(bracketedTexts(), { phase: "recognizing" }),
      line(bracketedTexts(), { phase: "off" }, { kind: "text", text: "a" }),
      line(bracketedTexts(), { phase: "off" }, { kind: "deleted" }),
      ...failures.map((failure) =>
        line(bracketedTexts(), { phase: "off" }, { kind: "failure", failure }),
      ),
    ];
    // Outside the phrases there is only the time of the recording.
    for (const text of shown) expect(text).toMatch(/^⟦[^⟦⟧]+⟧(0:12)?⟦Cancel⟧$/);
  });

  it("VOICE-13, LANG-14: names the command to run in every language", () => {
    const end = { kind: "failure", failure: "not_installed" } as const;
    for (const language of ["en", "ru"]) {
      expect(line(textsOf(language), { phase: "off" }, end)).toContain(": crawdad speech install");
    }
  });

  it("LANG-14: says in Russian how little time is left", () => {
    expect(line(textsOf("ru"), { ...recording, ending: true })).toMatch(
      /^Микрофон включён, запись закончится меньше чем через \d+ секунд[уы]?0:12Отменить$/,
    );
  });
});
