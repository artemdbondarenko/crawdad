import type { LanguageFn } from "highlight.js";
import bash from "highlight.js/lib/languages/bash";
import diff from "highlight.js/lib/languages/diff";
import java from "highlight.js/lib/languages/java";
import javascript from "highlight.js/lib/languages/javascript";
import json from "highlight.js/lib/languages/json";
import python from "highlight.js/lib/languages/python";
import typescript from "highlight.js/lib/languages/typescript";
import yaml from "highlight.js/lib/languages/yaml";

/** A language of code that the client knows. */
export interface CodeLanguage {
  /** How the owner sees it in the list. */
  readonly title: string;
  /** What the info string of a fence may call it, in lower case. The first one is its name in the client. */
  readonly names: readonly [string, ...string[]];
  /** Its rules in `highlight.js`; code without them is not highlighted. */
  readonly grammar?: LanguageFn;
}

export const PLAIN_TEXT: CodeLanguage = {
  title: "Plain text",
  names: ["text", "txt", "plain", "plaintext"],
};

/** The table "Languages of code" of the spec, in the order of the list. Nothing else in the client knows a language. */
export const CODE_LANGUAGES: readonly CodeLanguage[] = [
  PLAIN_TEXT,
  { title: "Bash", names: ["bash", "sh", "shell", "zsh"], grammar: bash },
  { title: "Diff", names: ["diff", "patch"], grammar: diff },
  { title: "Java", names: ["java"], grammar: java },
  {
    title: "JavaScript",
    names: ["javascript", "js", "jsx", "mjs", "cjs"],
    grammar: javascript,
  },
  { title: "JSON", names: ["json", "jsonc"], grammar: json },
  { title: "Python", names: ["python", "py", "python3"], grammar: python },
  { title: "TypeScript", names: ["typescript", "ts", "tsx", "mts", "cts"], grammar: typescript },
  { title: "YAML", names: ["yaml", "yml"], grammar: yaml },
];

/** The language that the word of an info string names (`UI-44`), if the client knows it. */
export function codeLanguage(word: string): CodeLanguage | undefined {
  const name = word.toLowerCase();
  return CODE_LANGUAGES.find(({ names }) => names.includes(name));
}

/** A word of an info string that may be shown as it is (`UI-44`): short, and nothing that could pass for more. */
const WORD = /^[a-z0-9+#.\-_]{1,20}$/i;

/** The language of a block whose info string has this word: an unknown one is shown and has no rules (`UI-44`). */
export function namedLanguage(word: string): CodeLanguage {
  return codeLanguage(word) ?? (WORD.test(word) ? { title: word, names: [word] } : PLAIN_TEXT);
}
