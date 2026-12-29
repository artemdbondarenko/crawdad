/**
 * The images in a text segment of an answer, by the rules of `PIC-21`. The service finds them by the same ones
 * (`PictureMarks.java`), and both are tested with `protocol/vectors/agent-pictures.json`.
 */

/** The longest an image may be, in UTF-16 code units. */
const MAX_LENGTH = 4096;

/** An image: where it is in the text, and its destination as it is written. */
export interface PictureMark {
  readonly start: number;
  readonly end: number;
  readonly source: string;
}

/** The images of a whole text segment, in order. The time it takes grows with the length of the text. */
export function pictureMarks(text: string): PictureMark[] {
  const marks: PictureMark[] = [];
  let start = 0;
  for (const line of text.split(/[\n\r]/)) {
    // Most lines hold none, and an answer is read again as it grows.
    if (line.includes("![")) {
      for (const mark of imagesOf(line))
        marks.push({ ...mark, start: start + mark.start, end: start + mark.end });
    }
    start += line.length + 1;
  }
  return marks;
}

function imagesOf(text: string): PictureMark[] {
  const line = new Line(text);
  const marks: PictureMark[] = [];
  let at = 0;
  while (at < text.length) {
    if (text[at] === "\\") {
      at += isPunctuation(text.charCodeAt(at + 1)) ? 2 : 1;
    } else if (text.startsWith("![", at)) {
      const mark = line.image(at);
      if (mark && mark.end - at <= MAX_LENGTH) {
        marks.push(mark);
        at = mark.end;
      } else {
        at += 2;
      }
    } else {
      at++;
    }
  }
  return marks;
}

function isPunctuation(code: number): boolean {
  return (
    (code > 0x20 && code < 0x30) ||
    (code > 0x39 && code < 0x41) ||
    (code > 0x5a && code < 0x61) ||
    (code > 0x7a && code < 0x7f)
  );
}

/** A line with what closes each of its brackets, so that no part of it is read again for every image. */
class Line {
  private readonly escaped: Uint8Array;
  /** Where the bracket or the parenthesis at an index closes; 0 when it does not. */
  private readonly closing: Uint32Array;
  /** The first space or control character from an index on. */
  private readonly blank: Uint32Array;
  /** How many parentheses are open before an index. */
  private readonly depth: Int32Array;

  constructor(private readonly text: string) {
    const length = text.length;
    this.escaped = new Uint8Array(length + 1);
    this.closing = new Uint32Array(length + 1);
    this.blank = new Uint32Array(length + 1);
    this.depth = new Int32Array(length + 1);
    const brackets: number[] = [];
    const parentheses: number[] = [];
    for (let at = 0; at < length; at++) {
      let depth = this.depth[at] ?? 0;
      if (!this.escaped[at]) {
        const char = text[at];
        if (char === "\\" && isPunctuation(text.charCodeAt(at + 1))) this.escaped[at + 1] = 1;
        else if (char === "[") brackets.push(at);
        else if (char === "]") this.close(brackets, at);
        else if (char === "(") {
          parentheses.push(at);
          depth++;
        } else if (char === ")") {
          this.close(parentheses, at);
          depth--;
        }
      }
      this.depth[at + 1] = depth;
    }
    let blank = length;
    this.blank[length] = length;
    for (let at = length - 1; at >= 0; at--) {
      const code = text.charCodeAt(at);
      if (code <= 0x20 || code === 0x7f) blank = at;
      this.blank[at] = blank;
    }
  }

  private close(open: number[], at: number): void {
    const from = open.pop();
    if (from !== undefined) this.closing[from] = at;
  }

  /** The image that begins at `start`, if there is one. */
  image(start: number): PictureMark | undefined {
    const { text } = this;
    const described = this.closing[start + 1];
    if (!described || text[described + 1] !== "(") return undefined;
    const open = described + 1;
    const from = this.spaces(open + 1);
    let source: string;
    let after: number;
    if (text[from] === "<") {
      const to = this.next(from + 1, "<>");
      if (text[to] !== ">" || to - from > MAX_LENGTH) return undefined;
      source = text.slice(from + 1, to);
      after = to + 1;
    } else {
      const blank = this.blank[from] ?? text.length;
      const close = this.closing[open];
      after = close && close < blank ? close : blank;
      // A long one is not copied, or many images inside one another would take the square of the time.
      if (this.depth[after] !== this.depth[from] || after - from > MAX_LENGTH) return undefined;
      source = text.slice(from, after);
    }
    const end = this.tail(after);
    return end === undefined ? undefined : { start, end, source };
  }

  /** The end of an image whose destination ends at `after`: a title may follow. */
  private tail(after: number): number | undefined {
    const at = this.spaces(after);
    const char = this.text[at];
    if (char === ")") return at + 1;
    if (at === after || (char !== '"' && char !== "'" && char !== "(")) return undefined;
    const titled = char === "(" ? this.closing[at] : this.next(at + 1, char);
    if (!titled || titled === this.text.length) return undefined;
    const end = this.spaces(titled + 1);
    return this.text[end] === ")" ? end + 1 : undefined;
  }

  private spaces(from: number): number {
    let at = from;
    while (this.text[at] === " ") at++;
    return at;
  }

  /** The first of `chars` from `from` on that is not escaped, or the end of the line. */
  private next(from: number, chars: string): number {
    let at = from;
    while (at < this.text.length && (this.escaped[at] || !chars.includes(this.text[at] ?? "")))
      at++;
    return at;
  }
}
