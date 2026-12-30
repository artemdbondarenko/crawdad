import {
  codeLanguage,
  highlightWholeCode,
  languageOfFile,
  type HighlightedPiece,
} from "@crawdad/shared";
import type { ChangedLine, LineColours } from "./changed-code";

/** Longer than this no colours are waited for, the start of the worker included (`VIEW-4`). */
const LONGEST_MS = 2_000;
/** Code whose colours need more pieces stays plain. */
const MOST_PIECES = 50_000;

/** What the worker gets: the first name of the language and the two contents. */
export interface ColourRequest {
  readonly language: string;
  readonly now: string;
  readonly before: string;
}

/** The part of a `Worker` that is used here. */
export interface ColourWorker {
  onmessage: ((event: MessageEvent<LineColours | undefined>) => void) | null;
  onerror: ((event: ErrorEvent) => void) | null;
  postMessage(request: ColourRequest): void;
  terminate(): void;
}

/** Colours the code of one file at a time in a worker, so that the page goes on answering the owner. */
export class FileHighlighter {
  private worker: ColourWorker | undefined;
  /** Ends the wait for the file before. */
  private giveUp: (() => void) | undefined;

  constructor(
    private readonly start: () => ColourWorker = () =>
      new Worker(new URL("./code-worker.ts", import.meta.url), { type: "module" }),
  ) {}

  /** The colours for the lines of the file `path`; undefined when it stays plain or another one came after it. */
  colour(path: string, lines: readonly ChangedLine[]): Promise<LineColours | undefined> {
    this.giveUp?.();
    const language = languageOfFile(path);
    if (!language.grammar || lines.length === 0) return Promise.resolve(undefined);
    const of = (other: ChangedLine["change"]): string =>
      lines
        .filter(({ change }) => change !== other)
        .map(({ text }) => text)
        .join("\n");
    const isChanged = lines.some(({ change }) => change === "removed");
    const request = {
      language: language.names[0],
      now: of("removed"),
      before: isChanged ? of("added") : "",
    };
    return new Promise((resolve) => {
      const worker = this.running();
      if (!worker) {
        resolve(undefined);
        return;
      }
      const done = (colours: LineColours | undefined): void => {
        clearTimeout(timer);
        this.giveUp = undefined;
        resolve(colours);
      };
      const end = (): void => {
        worker.terminate();
        this.worker = undefined;
        done(undefined);
      };
      const timer = setTimeout(end, LONGEST_MS);
      this.giveUp = end;
      worker.onmessage = ({ data }) => done(data);
      worker.onerror = end;
      worker.postMessage(request);
    });
  }

  private running(): ColourWorker | undefined {
    try {
      this.worker ??= this.start();
    } catch {
      // Without a worker the code is plain.
    }
    return this.worker;
  }
}

/** What the worker does with a request; undefined when the code stays plain. */
export function colourFile({ language, now, before }: ColourRequest): LineColours | undefined {
  const known = codeLanguage(language);
  if (!known) return undefined;
  const contents = [now, before].map((code) => highlightWholeCode(code, known));
  const count = contents.reduce((sum, pieces) => sum + (pieces?.length ?? 0), 0);
  if (count > MOST_PIECES) return undefined;
  const [ofNow, ofBefore] = contents.map((pieces) => pieces && linesOf(pieces));
  return { now: ofNow, before: ofBefore };
}

/** The pieces of each line, without the line breaks. */
function linesOf(pieces: readonly HighlightedPiece[]): HighlightedPiece[][] {
  const lines: HighlightedPiece[][] = [[]];
  for (const piece of pieces) {
    for (const [index, text] of piece.text.split("\n").entries()) {
      if (index > 0) lines.push([]);
      if (text !== "") lines.at(-1)?.push({ ...piece, text });
    }
  }
  return lines;
}
