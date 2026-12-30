import type { LanguageFn } from "highlight.js";
import bash from "highlight.js/lib/languages/bash";
import diff from "highlight.js/lib/languages/diff";
import java from "highlight.js/lib/languages/java";
import javascript from "highlight.js/lib/languages/javascript";
import json from "highlight.js/lib/languages/json";
import python from "highlight.js/lib/languages/python";
import typescript from "highlight.js/lib/languages/typescript";
import yaml from "highlight.js/lib/languages/yaml";

/** What tells a language in a code that nobody named: a line of it, and the one after it when `next` is there. */
export interface Sign {
  readonly line: RegExp;
  readonly next?: RegExp;
  /** 2 unless the sign is a weaker or a stronger one; a code needs 2 in all. */
  readonly weight?: number;
}

/** A language of code that the client knows. */
export interface CodeLanguage {
  /** How the owner sees it in the list. */
  readonly title: string;
  /** What the info string of a fence may call it, in lower case. The first one is its name in the client. */
  readonly names: readonly [string, ...string[]];
  /** Its rules in `highlight.js`; code without them is not highlighted. */
  readonly grammar?: LanguageFn;
  /** For a guess (`UI-44`). A pattern reads one line only, so it must not need more. */
  readonly signs?: readonly Sign[];
  /** Whether a whole code is surely of this language. */
  readonly isWhole?: (code: string) => boolean;
  /** The name of the language that has all of its code but what its own signs tell. */
  readonly within?: string;
}

/** Decides alone. */
const SURE = 100;

function isJson(code: string): boolean {
  if (!/^\s*[[{]/.test(code)) return false;
  try {
    JSON.parse(code);
    return true;
  } catch {
    return false;
  }
}

export const PLAIN_TEXT: CodeLanguage = {
  title: "Plain text",
  names: ["text", "txt", "plain", "plaintext"],
};

/** The table "Languages of code" of the spec, in the order of the list. Nothing else in the client knows a language. */
export const CODE_LANGUAGES: readonly CodeLanguage[] = [
  PLAIN_TEXT,
  {
    title: "Bash",
    names: ["bash", "sh", "shell", "zsh"],
    grammar: bash,
    signs: [
      { line: /^#!.*\b(ba|z|da)?sh\b/, weight: 3 },
      {
        line: /^\s*(\$ )?(sudo |npm |pnpm |yarn |git |cd |curl |docker |mkdir |export |apt |pip |echo |chmod |cp |mv |rm |ls |cat |grep |systemctl |\.\/\w)/,
      },
      { line: /\bthen$|^\s*(fi|done|esac)\b/ },
      { line: /\$\{?\w+\}?["/ ]|\$\(/, weight: 1 },
      { line: /^set -[a-z]/ },
      { line: / \| \w+/, weight: 1 },
    ],
  },
  {
    title: "Diff",
    names: ["diff", "patch"],
    grammar: diff,
    // Without these a diff looks like a list of YAML, or like the code in it.
    signs: [
      { line: /^diff --git /, weight: SURE },
      { line: /^@@ -\d+(,\d+)? \+\d+/, weight: SURE },
      { line: /^--- \S/, next: /^\+\+\+ \S/, weight: SURE },
    ],
  },
  {
    title: "Java",
    names: ["java"],
    grammar: java,
    signs: [
      {
        line: /^\s*(public|private|protected) [\w<>[\],]+ [\w<>[\], ]*\w *[({=;]/,
      },
      { line: /^import (static )?[a-z]+(\.\w+)+;/ },
      { line: /System\.out\.|\bnew \w+<>\(|@Override\b/ },
      { line: /\b(List|Map|Set|String|int|boolean|var)(<[^>]+>)? \w+ = .*;$/ },
      { line: /^(final |sealed |abstract )*(class|record|enum) \w+.*\{/ },
      { line: /\} catch \(\w+ \w+\)/ },
      { line: /\w+::\w+/ },
    ],
  },
  {
    title: "JavaScript",
    names: ["javascript", "js", "jsx", "mjs", "cjs"],
    grammar: javascript,
    signs: [
      { line: /\b(const|let) (\w+|\{[^}]*\}|\[[^\]]*\]) = / },
      { line: /=> *[{(\w]/ },
      { line: /\bconsole\.log\(|\brequire\(["']|\bdocument\.|module\.exports/ },
      { line: /^\s*(export )?(default )?(async )?function\*? ?\w*\(/ },
      { line: /^(import .* from ["']|export (default|const|\{))/ },
      { line: /===|!==/ },
      { line: /for \((const|let) / },
    ],
  },
  {
    title: "JSON",
    names: ["json", "jsonc"],
    grammar: json,
    isWhole: isJson,
    // JSON with comments, or cut short.
    signs: [{ line: /^\s*\{\s*$/, next: /^\s*("[^"]+"\s*:|\/\/)/ }],
  },
  {
    title: "Python",
    names: ["python", "py", "python3"],
    grammar: python,
    signs: [
      // These two are found in no other language here, while types in them look like TypeScript or YAML.
      { line: /^\s*(async )?def \w+\(.*\).*:(\s|$)/, weight: 4 },
      { line: /^\s*class \w+(\(.*\))?:(\s|$)/, weight: 4 },
      { line: /^\s*(from [\w.]+ )?import [\w., *]+$/ },
      { line: /^\s*(if|for|while|with|elif|else|try|except)\b.*:\s*$/ },
      { line: /\bself\.|\bprint\(|__\w+__|\bNone\b|\bTrue\b/ },
      { line: /\[.+ for \w+ in .+\]/ },
    ],
  },
  {
    title: "TypeScript",
    names: ["typescript", "ts", "tsx", "mts", "cts"],
    grammar: typescript,
    within: "javascript",
    signs: [
      { line: /^\s*(export )?(interface \w+(<[^>]+>)?\s*(\{|extends)|type \w+(<[^>]+>)?\s*=)/ },
      { line: /[(,]\s*\w+\??: *(readonly )?[\w<>[\]|]+[,)]/ },
      { line: /\): *[\w<>[\]|][\w<>[\]| ]*(=>|\{)/ },
      { line: /^\s*(private|public|readonly|protected)( readonly)? \w+\??: / },
      { line: /^import type / },
      { line: /new (Map|Set)<\w+/ },
      { line: /\b(const|let) \w+: / },
    ],
  },
  {
    title: "YAML",
    names: ["yaml", "yml"],
    grammar: yaml,
    signs: [
      { line: /^[\w.-]+:\s*$/, next: /^\s+[\w-]+/ },
      { line: /^\s*- [\w-]+: / },
      { line: /^---$/ },
      { line: /^\s+[\w.-]+: [^;{]*$/ },
    ],
  },
];

/** The language that the word of an info string names (`UI-44`), if the client knows it. */
export function codeLanguage(word: string): CodeLanguage | undefined {
  const name = word.toLowerCase();
  return CODE_LANGUAGES.find(({ names }) => names.includes(name));
}

/** The language of a file, by the extension of its name (`VIEW-4`); it is not guessed. */
export function languageOfFile(path: string): CodeLanguage {
  const extension = /[^/]\.([^./]+)$/.exec(path)?.[1];
  return (extension && codeLanguage(extension)) || PLAIN_TEXT;
}

/** A word of an info string that may be shown as it is (`UI-44`): short, and nothing that could pass for more. */
const WORD = /^[a-z0-9+#.\-_]{1,20}$/i;

/** The language of a block whose info string has this word: an unknown one is shown and has no rules (`UI-44`). */
export function namedLanguage(word: string): CodeLanguage {
  return codeLanguage(word) ?? (WORD.test(word) ? { title: word, names: [word] } : PLAIN_TEXT);
}
