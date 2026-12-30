import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChangedLine, LineColours } from "./changed-code";
import {
  colourFile,
  FileHighlighter,
  type ColourRequest,
  type ColourWorker,
} from "./file-highlighter";

/** A worker that answers when the test says so. */
class FakeWorker implements ColourWorker {
  onmessage: ColourWorker["onmessage"] = null;
  onerror: ColourWorker["onerror"] = null;
  readonly requests: ColourRequest[] = [];
  isEnded = false;
  postMessage(request: ColourRequest): void {
    this.requests.push(request);
  }
  terminate(): void {
    this.isEnded = true;
  }
  answer(colours: LineColours | undefined): void {
    this.onmessage?.({ data: colours } as MessageEvent<LineColours | undefined>);
  }
}

let workers: FakeWorker[];
let highlighter: FileHighlighter;
const LINES: ChangedLine[] = [
  { change: "same", text: "let a;" },
  { change: "removed", text: "let b;" },
  { change: "added", text: "let c;" },
];
const COLOURS: LineColours = { now: [[{ kind: "keyword", text: "let" }]] };

beforeEach(() => {
  vi.useFakeTimers();
  workers = [];
  highlighter = new FileHighlighter(() => {
    const worker = new FakeWorker();
    workers.push(worker);
    return worker;
  });
});
afterEach(() => vi.useRealTimers());

describe("FileHighlighter", () => {
  it("VIEW-4: gives the worker both contents and keeps it for the next file", async () => {
    const first = highlighter.colour("src/a.TS", LINES);
    expect(workers[0]?.requests).toEqual([
      { language: "typescript", now: "let a;\nlet c;", before: "let a;\nlet b;" },
    ]);
    workers[0]?.answer(COLOURS);
    expect(await first).toBe(COLOURS);
    void highlighter.colour("b.ts", LINES.slice(0, 1));
    expect(workers).toHaveLength(1);
    expect(workers[0]?.requests[1]?.before).toBe("");
  });

  it("VIEW-4: leaves the code plain after two seconds and ends the worker", async () => {
    const colours = highlighter.colour("a.ts", LINES);
    vi.advanceTimersByTime(1_999);
    expect(workers[0]?.isEnded).toBe(false);
    vi.advanceTimersByTime(1);
    expect(await colours).toBeUndefined();
    expect(workers[0]?.isEnded).toBe(true);
    void highlighter.colour("a.ts", LINES);
    expect(workers).toHaveLength(2);
  });

  it.each(["b.ts", "notes"])("VIEW-4: %s after it ends the file before", async (next) => {
    const first = highlighter.colour("a.ts", LINES);
    void highlighter.colour(next, LINES);
    expect(await first).toBeUndefined();
    expect(workers[0]?.isEnded).toBe(true);
  });

  it.each(["notes", "a.unknown", ".ts", "dir.ts/file", "a.txt"])(
    "VIEW-4: does not guess the language of %s",
    async (path) => {
      expect(await highlighter.colour(path, LINES)).toBeUndefined();
      expect(workers).toEqual([]);
    },
  );

  it("VIEW-4: the code is plain when the worker fails or cannot start", async () => {
    const colours = highlighter.colour("a.ts", LINES);
    workers[0]?.onerror?.({} as ErrorEvent);
    expect(await colours).toBeUndefined();
    const none = new FileHighlighter(() => {
      throw new Error("refused");
    });
    expect(await none.colour("a.ts", LINES)).toBeUndefined();
  });
});

describe("colourFile", () => {
  const request = (now: string, before = ""): ColourRequest => ({
    language: "typescript",
    now,
    before,
  });

  it("VIEW-4: gives the pieces of each line, also when a piece goes over several", () => {
    const { now, before } = colourFile(request("/* a\n\nb */\nlet x;", "let y;")) ?? {};
    expect(now).toEqual([
      [{ kind: "comment", text: "/* a" }],
      [],
      [{ kind: "comment", text: "b */" }],
      expect.arrayContaining([{ kind: "keyword", text: "let" }]),
    ]);
    expect(before?.[0]?.[0]).toEqual({ kind: "keyword", text: "let" });
  });

  it("VIEW-4: colours code that is too long for the chat", () => {
    const long = `let a = "${"x".repeat(2_000)}";\n`.repeat(20);
    expect(colourFile(request(long))?.now?.[19]?.[0]).toEqual({ kind: "keyword", text: "let" });
  });

  it("VIEW-4: leaves code of more than 50,000 pieces plain", () => {
    expect(colourFile(request("let a;\n".repeat(20_000)))?.now).toBeDefined();
    expect(colourFile(request("let a;\n".repeat(26_000)))).toBeUndefined();
  });

  it("VIEW-4: a language nobody knows stays plain", () => {
    expect(colourFile({ language: "nothing", now: "a", before: "" })).toBeUndefined();
  });
});
