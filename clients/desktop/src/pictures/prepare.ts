import { readHeader, type PictureType } from "./header";

/** The longer side of a picture that is sent, in pixels (`PIC-18`). */
export const MAX_SIDE = 3840;
/** The bytes of a picture that is sent (`PIC-18`). */
export const MAX_BYTES = 7_000_000;
/** The most pixels of a picture that is decoded (`PIC-18`). */
export const MAX_PIXELS = 50_000_000;

/** A picture as it will be sent; `reduced` when the client made it smaller (`PIC-5`). */
export interface PreparedPicture {
  blob: Blob;
  type: PictureType;
  width: number;
  height: number;
  reduced: boolean;
}

/**
 * Why a picture is not taken: it is no PNG, JPEG or WebP; it is damaged; it has too many pixels to decode; or the
 * browser gave back something else than was drawn.
 */
export type PictureRefusal = "format" | "unreadable" | "too_large" | "altered";

/** Something with a size that a surface can draw. */
export interface Drawable {
  readonly width: number;
  readonly height: number;
}

/** A picture decoded by the browser; it is to be closed, since it may take hundreds of megabytes. */
export interface Decoded extends Drawable {
  close(): void;
}

export interface Surface extends Drawable {
  /** Fills the surface with a colour. */
  fill(colour: string): void;
  /** Draws the whole of `source` over the whole surface. */
  draw(source: Drawable): void;
  /** The pixels, four bytes each, as the browser lets the page read them. */
  pixels(): Uint8ClampedArray;
  /** The file of what is drawn; the browser may choose another type than the one asked for. */
  encode(type: PictureType): Promise<Blob | null>;
}

/** What the browser does with pictures; the tests have one of their own. */
export interface Drawing {
  decode(blob: Blob): Promise<Decoded>;
  surface(width: number, height: number): Surface;
}

/**
 * Makes a pasted picture ready to be sent (`PIC-2`, `PIC-3`, `PIC-5`). One within the limits stays the bytes it is;
 * a larger one is made smaller and checked against what it was made from.
 */
export async function preparePicture(
  file: Blob,
  drawing: Drawing,
): Promise<PreparedPicture | PictureRefusal> {
  const header = readHeader(new Uint8Array(await file.arrayBuffer()));
  if (typeof header === "string") return header;
  if (header.width * header.height > MAX_PIXELS) return "too_large";
  if (Math.max(header.width, header.height) <= MAX_SIDE && file.size <= MAX_BYTES) {
    // The type is the one the content has, whatever the clipboard called it.
    return { ...header, blob: new Blob([file], { type: header.type }), reduced: false };
  }
  let source: Decoded;
  try {
    source = await drawing.decode(file);
  } catch {
    return "unreadable";
  }
  try {
    return await reduce(source, header.type, drawing);
  } finally {
    source.close();
  }
}

/** How much smaller each next attempt is, while the file is still above the limit. */
const STEP = 0.75;

async function reduce(
  source: Decoded,
  type: PictureType,
  drawing: Drawing,
): Promise<PreparedPicture | PictureRefusal> {
  if (!readsBackWhatItDrew(drawing)) return "altered";
  // A photo saved as PNG may stay above the limit at any useful size; WebP keeps its transparency.
  const types: PictureType[] = type === "image/png" ? [type, "image/webp"] : [type];
  let scale = Math.min(1, MAX_SIDE / Math.max(source.width, source.height));
  for (;;) {
    const width = Math.max(1, Math.round(source.width * scale));
    const height = Math.max(1, Math.round(source.height * scale));
    const surface = drawing.surface(width, height);
    surface.draw(source);
    for (const wanted of types) {
      const blob = await surface.encode(wanted);
      if (!blob) return "altered";
      if (blob.size > MAX_BYTES) continue;
      const header = readHeader(new Uint8Array(await blob.arrayBuffer()));
      if (typeof header === "string" || header.width !== width || header.height !== height) {
        return "altered";
      }
      if (!(await looksLike(blob, source, drawing))) return "altered";
      return { ...header, blob: new Blob([blob], { type: header.type }), reduced: true };
    }
    if (width === 1 && height === 1) return "altered";
    scale *= STEP;
  }
}

/** How far a colour may be from the one drawn: a browser may shift what a page reads by a little on purpose. */
const SHIFT = 4;

/** Whether the page can read what it draws: some settings against tracking give back white or noise instead. */
function readsBackWhatItDrew(drawing: Drawing): boolean {
  return [["#c81e14", [200, 30, 20]] as const, ["#0a5ad2", [10, 90, 210]] as const].every(
    ([colour, drawn]) => {
      const surface = drawing.surface(8, 8);
      surface.fill(colour);
      const pixels = surface.pixels();
      return pixels.every((value, index) => Math.abs(value - (drawn[index % 4] ?? 255)) <= SHIFT);
    },
  );
}

/** The side of the surface two pictures are compared on, and the blocks along it. */
const SAMPLE = 256;
const BLOCKS = 8;
/** How far the mean colours of a block may be apart: compression and another size change them by less. */
const DIFFERENCE = 24;

async function looksLike(blob: Blob, source: Drawable, drawing: Drawing): Promise<boolean> {
  let result: Decoded;
  try {
    result = await drawing.decode(blob);
  } catch {
    return false;
  }
  try {
    const expected = blockColours(source, drawing);
    const actual = blockColours(result, drawing);
    return actual.every((value, index) => Math.abs(value - (expected[index] ?? 0)) <= DIFFERENCE);
  } finally {
    result.close();
  }
}

/** The mean colour of each block, on white: means do not depend on how the browser scales a picture. */
function blockColours(picture: Drawable, drawing: Drawing): number[] {
  const surface = drawing.surface(SAMPLE, SAMPLE);
  surface.fill("#ffffff");
  surface.draw(picture);
  const pixels = surface.pixels();
  const side = SAMPLE / BLOCKS;
  const sums = new Array<number>(BLOCKS * BLOCKS * 3).fill(0);
  for (let y = 0; y < SAMPLE; y++) {
    for (let x = 0; x < SAMPLE; x++) {
      const block = (Math.floor(y / side) * BLOCKS + Math.floor(x / side)) * 3;
      for (let colour = 0; colour < 3; colour++) {
        sums[block + colour] =
          (sums[block + colour] ?? 0) + (pixels[(y * SAMPLE + x) * 4 + colour] ?? 0);
      }
    }
  }
  return sums.map((sum) => sum / (side * side));
}
