import { MAX_CHARS } from "./highlight";
import { CODE_LANGUAGES, type CodeLanguage, type Sign } from "./languages";

/** How much of a code is read for a guess (`UI-45`): each sign reads one line, so no code makes it slow. */
const MAX_LINES = 100;
const MAX_READ_CHARS = 4_000;
const MAX_LINE_CHARS = 200;

/** One sign is enough, but two that only hint at a language are needed. */
const ENOUGH = 2;

/**
 * The language of a code that the agent did not name (`UI-44`), by signs in it; undefined when no language has enough
 * of them, or when two have as many. No language is better than a wrong one: the owner sees **Plain text** and can choose.
 */
export function guessLanguage(code: string): CodeLanguage | undefined {
  const lines = firstLines(code);
  const whole = code.length <= MAX_CHARS ? code : undefined;
  const scores = CODE_LANGUAGES.map((language) => ({
    language,
    score: scoreOf(language, lines, whole),
  }));
  const best = Math.max(...scores.map(({ score }) => score));
  if (best < ENOUGH) return undefined;
  const [first, ...others] = scores
    .filter(({ score }) => score === best)
    .map(({ language }) => language);
  // TypeScript has all the signs of JavaScript too, so one sign of its own decides between the two.
  const narrower = scores.find(
    ({ language, score }) => score > 0 && language.within === first?.names[0],
  );
  const chosen = narrower?.language ?? first;
  return others.every((other) => other === chosen) ? chosen : undefined;
}

function scoreOf(
  { signs = [], isWhole }: CodeLanguage,
  lines: readonly string[],
  whole: string | undefined,
): number {
  if (whole !== undefined && isWhole?.(whole)) return Infinity;
  return signs
    .filter((sign) => lines.some((line, index) => has(sign, line, lines[index + 1] ?? "")))
    .reduce((score, { weight = ENOUGH }) => score + weight, 0);
}

function has({ line, next }: Sign, one: string, following: string): boolean {
  return line.test(one) && (!next || next.test(following));
}

function firstLines(code: string): string[] {
  const lines: string[] = [];
  let read = 0;
  let start = 0;
  while (start < code.length && lines.length < MAX_LINES && read < MAX_READ_CHARS) {
    const found = code.indexOf("\n", start);
    const end = found < 0 ? code.length : found;
    const line = code.slice(
      start,
      Math.min(end, start + MAX_LINE_CHARS, start + MAX_READ_CHARS - read),
    );
    lines.push(line);
    read += line.length;
    start = end + 1;
  }
  return lines;
}
