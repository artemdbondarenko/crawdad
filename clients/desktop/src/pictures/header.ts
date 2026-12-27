/** The formats of a picture (`PIC-2`). */
export type PictureType = "image/png" | "image/jpeg" | "image/webp";

/** What the start of a file says about its picture; the size is as the picture is shown. */
export interface PictureHeader {
  type: PictureType;
  width: number;
  height: number;
}

/**
 * Reads the format and the size of a picture from its bytes, without decoding it (`PIC-2`, `PIC-3`): `format` when it
 * is no PNG, JPEG or WebP, `unreadable` when it begins like one but its size cannot be read.
 */
export function readHeader(bytes: Uint8Array): PictureHeader | "format" | "unreadable" {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const read = readerOf(bytes);
  if (!read) return "format";
  try {
    const size = read.size(view);
    if (!size || size.width === 0 || size.height === 0) return "unreadable";
    return { type: read.type, ...size };
  } catch (error) {
    // The file ends before what its own lengths promise.
    if (error instanceof RangeError) return "unreadable";
    throw error;
  }
}

interface Size {
  width: number;
  height: number;
}

interface Reader {
  type: PictureType;
  size: (view: DataView) => Size | undefined;
}

function readerOf(bytes: Uint8Array): Reader | undefined {
  if (startsWith(bytes, 0, "\x89PNG\r\n\x1a\n")) return { type: "image/png", size: pngSize };
  if (startsWith(bytes, 0, "\xff\xd8\xff")) return { type: "image/jpeg", size: jpegSize };
  if (startsWith(bytes, 0, "RIFF") && startsWith(bytes, 8, "WEBP")) {
    return { type: "image/webp", size: webpSize };
  }
  return undefined;
}

function startsWith(bytes: Uint8Array, at: number, words: string): boolean {
  return [...words].every((letter, index) => bytes[at + index] === letter.charCodeAt(0));
}

function wordAt(view: DataView, at: number): string {
  return String.fromCharCode(...[0, 1, 2, 3].map((index) => view.getUint8(at + index)));
}

function pngSize(view: DataView): Size | undefined {
  if (wordAt(view, 12) !== "IHDR") return undefined;
  return { width: view.getUint32(16), height: view.getUint32(20) };
}

function webpSize(view: DataView): Size | undefined {
  switch (wordAt(view, 12)) {
    case "VP8 ":
      if (view.getUint8(23) !== 0x9d || view.getUint16(24) !== 0x012a) return undefined;
      return {
        width: view.getUint16(26, true) & 0x3fff,
        height: view.getUint16(28, true) & 0x3fff,
      };
    case "VP8L": {
      if (view.getUint8(20) !== 0x2f) return undefined;
      const bits = view.getUint32(21, true);
      return { width: (bits & 0x3fff) + 1, height: ((bits >>> 14) & 0x3fff) + 1 };
    }
    case "VP8X":
      return {
        width: (view.getUint32(24, true) & 0xffffff) + 1,
        height: (view.getUint32(26, true) >>> 8) + 1,
      };
    default:
      return undefined;
  }
}

/** Goes over the segments up to the one with the size; the rotation, if any, is in a segment before it. */
function jpegSize(view: DataView): Size | undefined {
  let turned = false;
  let at = 2;
  for (;;) {
    if (view.getUint8(at) !== 0xff) return undefined;
    const marker = view.getUint8(at + 1);
    if (marker === 0xff) {
      // A fill byte before a marker.
      at += 1;
      continue;
    }
    const isSize = marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker);
    if (isSize) {
      const height = view.getUint16(at + 5);
      const width = view.getUint16(at + 7);
      return turned ? { width: height, height: width } : { width, height };
    }
    // The picture itself or its end came before its size.
    if (marker === 0xda || marker === 0xd9) return undefined;
    const length = view.getUint16(at + 2);
    if (length < 2) return undefined;
    if (marker === 0xe1) {
      turned ||= isTurned(new DataView(view.buffer, view.byteOffset + at + 4, length - 2));
    }
    at += 2 + length;
  }
}

/** Whether the Exif data asks to show the picture on its side: an orientation of 5 to 8. */
function isTurned(exif: DataView): boolean {
  try {
    if (wordAt(exif, 0) !== "Exif") return false;
    const start = 6;
    const little = exif.getUint16(start) === 0x4949;
    const directory = start + exif.getUint32(start + 4, little);
    const entries = exif.getUint16(directory, little);
    for (let index = 0; index < entries; index++) {
      const entry = directory + 2 + index * 12;
      if (exif.getUint16(entry, little) === 0x0112) {
        const orientation = exif.getUint16(entry + 8, little);
        return orientation >= 5 && orientation <= 8;
      }
    }
    return false;
  } catch (error) {
    // Damaged Exif data asks for nothing.
    if (error instanceof RangeError) return false;
    throw error;
  }
}
