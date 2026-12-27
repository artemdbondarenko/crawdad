/** The first bytes of picture files, as far as the size is read from them. */

const two = (value: number): number[] => [(value >>> 8) & 255, value & 255];
const four = (value: number): number[] => [...two(value >>> 16), ...two(value)];
const little = (value: number, bytes: number): number[] =>
  Array.from({ length: bytes }, (_, index) => Math.floor(value / 256 ** index) & 255);
const letters = (words: string): number[] => [...words].map((letter) => letter.charCodeAt(0));

export function png(width: number, height: number): number[] {
  return [
    ...letters("\x89PNG\r\n\x1a\n"),
    ...four(13),
    ...letters("IHDR"),
    ...four(width),
    ...four(height),
    8,
    6,
    0,
    0,
    0,
  ];
}

export function jpegSegment(marker: number, content: number[]): number[] {
  return [0xff, marker, ...two(content.length + 2), ...content];
}

/** `before` holds the segments before the one with the size. */
export function jpeg(width: number, height: number, before: number[] = []): number[] {
  return [
    0xff,
    0xd8,
    ...before,
    ...jpegSegment(0xc2, [8, ...two(height), ...two(width), 3, 1, 0x11, 0]),
  ];
}

/** Exif data with an entry before the orientation. */
export function exif(orientation: number, littleEndian = false): number[] {
  const number = (value: number, bytes: number) =>
    littleEndian ? little(value, bytes) : little(value, bytes).reverse();
  return jpegSegment(0xe1, [
    ...letters("Exif\0\0"),
    ...letters(littleEndian ? "II" : "MM"),
    ...number(42, 2),
    ...number(8, 4),
    ...number(2, 2),
    ...number(0x010f, 2),
    ...number(2, 2),
    ...number(1, 4),
    ...number(0, 4),
    ...number(0x0112, 2),
    ...number(3, 2),
    ...number(1, 4),
    ...number(orientation, 2),
    0,
    0,
  ]);
}

export function webp(kind: "VP8 " | "VP8L" | "VP8X", width: number, height: number): number[] {
  const size = {
    "VP8 ": () => [0, 0, 0, 0x9d, 0x01, 0x2a, ...little(width, 2), ...little(height, 2)],
    VP8L: () => [0x2f, ...little(width - 1 + (height - 1) * 0x4000, 4)],
    VP8X: () => [0, 0, 0, 0, ...little(width - 1, 3), ...little(height - 1, 3)],
  }[kind]();
  return [
    ...letters("RIFF"),
    0,
    0,
    0,
    0,
    ...letters("WEBP"),
    ...letters(kind),
    ...little(size.length, 4),
    ...size,
  ];
}
