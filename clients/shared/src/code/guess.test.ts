import { describe, expect, it } from "vitest";
import { guessLanguage } from "./guess";

const guess = (code: string): string | undefined => guessLanguage(code)?.title;

describe("the guess of the language of a code", () => {
  for (const [title, codes] of Object.entries({
    Java: [
      'public class Main {\n    public static void main(String[] args) {\n        System.out.println("Hello");\n    }\n}',
      "List<String> names = users.stream()\n    .map(User::getName)\n    .toList();",
      "record Point(int x, int y) {}",
    ],
    JavaScript: [
      "const add = (a, b) => a + b;\nconsole.log(add(1, 2));",
      "function debounce(fn, ms) {\n  let t;\n  return () => clearTimeout(t);\n}",
      "for (const x of items) {\n  total += x.price;\n}",
    ],
    TypeScript: [
      "interface User {\n  id: number;\n  name?: string;\n}",
      "type Result<T> = { ok: true; value: T } | { ok: false };",
      'const map = new Map<string, number>();\nmap.set("a", 1);\nconsole.log(map);',
    ],
    Python: [
      "def multiply(a, b):\n    return a * b",
      'with open("a.txt") as f:\n    data = f.read()',
      "squares = [n * n for n in range(10) if n % 2]",
      // The parameters look like TypeScript, and the fields like YAML.
      'def greet(name: str, times: int = 1) -> str:\n    return f"Hello, {name}"',
      "@dataclass\nclass Point:\n    x: int\n    y: int",
      "class Child(Parent):\n    name: str",
      "def f(x): return x",
      "def f(x: int):  # comment\n    return x",
    ],
    Bash: [
      "npm install\nnpm test",
      '#!/bin/bash\necho "Hello"',
      'for f in *.txt; do\n  echo "$f"\ndone',
      "./mvnw verify",
    ],
    JSON: ['{"a":1,"b":[1,2,3]}', '[{"id":1},{"id":2}]', '{\n  "a": 1,\n  ...\n}'],
    YAML: ["services:\n  web:\n    image: nginx", "---\napiVersion: v1", "- name: a\n- name: b"],
    Diff: [
      "--- a/x.py\n+++ b/x.py\n@@ -1,3 +1,3 @@\n def f():\n-    return 1\n+    return 2",
      "--- a/x.py\n+++ b/x.py",
      "@@ -10,2 +10,3 @@ class A {\n   int x;\n+  public int y;\n }",
      "diff --git a/a.ts b/a.ts\nnew file mode 100644",
    ],
  })) {
    it(`UI-44: is ${title} by its signs`, () => {
      for (const code of codes) expect(guess(code), code).toBe(title);
    });
  }

  it("UI-44: is nothing for other languages, for output and for text", () => {
    for (const code of [
      "",
      "\n\n",
      "Hello, world",
      "Error: Cannot find module 'x'\n    at Function.resolve (node:internal:1)",
      "src/\n├── main.ts\n└── util.ts",
      "HTTP/1.1 200 OK\nContent-Type: text/html",
      "SELECT * FROM users WHERE id = 1;",
      '<div class="a">\n  <p>Hello</p>\n</div>',
      'package main\n\nfunc main() {\n\tfmt.Println("hi")\n}',
      "type Query {\n  user(id: ID!): User\n}",
      "[INFO] Building crawdad 0.1.0\n[INFO] Tests run: 12, Failures: 0",
      "- buy milk\n- call Bob",
      "Name: Ann\nAge: 30",
      "{ not json",
      // Each needs the line that comes after it.
      "--- a/x.py",
      "--- a/x.py\nx",
      "services:",
      "services:\nweb",
      // Without a header a diff is too much like a list.
      "-timeout: 30\n+timeout: 60",
    ]) {
      expect(guess(code), code).toBeUndefined();
    }
  });

  it("UI-44: is nothing when two languages have as many signs, or when there are only weak ones", () => {
    // The import is a sign of Python, the other line is one of JavaScript.
    expect(guess("import os\nconsole.log(1)")).toBeUndefined();
    expect(guess("a | b")).toBeUndefined();
    expect(guess('a | b "$c"')).toBe("Bash");
  });

  it("UI-44: the signs of TypeScript decide over those of JavaScript, but not over another language", () => {
    const script = "const a = 1;\nif (a === b) console.log(a);\nfor (const c of d) e(c);";
    expect(guess(script)).toBe("JavaScript");
    expect(guess(`${script}\nlet x: string;`)).toBe("TypeScript");
    const java = "import a.b;\nSystem.out.println();\nrecord A() {}\nB::c";
    expect(guess(`${script}\nlet x: string;\n${java}`)).toBeUndefined();
  });

  const sign = "def f():";

  it("UI-45: reads 100 lines", () => {
    expect(guess(`${"\n".repeat(99)}${sign}`)).toBe("Python");
    expect(guess(`${"\n".repeat(100)}${sign}`)).toBeUndefined();
  });

  it("UI-45: reads 4,000 characters", () => {
    const line = `${"x".repeat(199)}\n`;
    // 20 lines of 199 leave 20 characters.
    expect(guess(`${line.repeat(20)}${" ".repeat(12)}${sign}`)).toBe("Python");
    expect(guess(`${line.repeat(20)}${" ".repeat(13)}${sign}`)).toBeUndefined();
  });

  it("UI-45: reads 200 characters of a line, and the lines after it", () => {
    expect(guess(`${" ".repeat(192)}${sign}`)).toBe("Python");
    expect(guess(`${" ".repeat(193)}${sign}`)).toBeUndefined();
    expect(guess(`${"x".repeat(1000)}\n${sign}`)).toBe("Python");
  });

  it("UI-45: reads code that may be JSON whole, up to the limit of one block", () => {
    const json = (length: number): string => `["${"x".repeat(length - 4)}"]`;
    expect(guess(json(20_000))).toBe("JSON");
    expect(guess(json(20_001))).toBeUndefined();
    expect(guess("[".repeat(20_000))).toBeUndefined();
  });
});
