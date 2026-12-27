import { describe, expect, it } from "vitest";
import { readHeader } from "./header";
import { exif, jpeg, jpegSegment, png, webp } from "./files.test-helper";

const read = (bytes: number[]) => readHeader(new Uint8Array(bytes));

describe("the header of a picture", () => {
  it("PIC-2, PIC-3: reads the size of a PNG", () => {
    expect(read(png(7680, 4320))).toEqual({ type: "image/png", width: 7680, height: 4320 });
  });

  it.each([
    ["without Exif data", [], false],
    ["shown as it is", exif(1), false],
    ["turned upside down", exif(3), false],
    ["on its side", exif(6), true],
    ["on its side, in the other byte order", exif(8, true), true],
  ])("PIC-3: reads the size of a JPEG %s", (_, before, turned) => {
    expect(read(jpeg(400, 300, before))).toEqual({
      type: "image/jpeg",
      width: turned ? 300 : 400,
      height: turned ? 400 : 300,
    });
  });

  it("PIC-3: passes over other segments, fill bytes and damaged Exif data of a JPEG", () => {
    const before = [
      ...jpegSegment(0xe0, [1, 2, 3]),
      0xff,
      ...jpegSegment(0xc4, [0, 9, 0, 9, 0, 9]),
      ...exif(6).slice(0, 2),
      0,
      12,
      ...exif(6).slice(4, 14),
    ];

    expect(read(jpeg(400, 300, before))).toEqual({ type: "image/jpeg", width: 400, height: 300 });
  });

  it.each(["VP8 ", "VP8L", "VP8X"] as const)(
    "PIC-3: reads the size of a WebP of the kind %s",
    (kind) => {
      expect(read(webp(kind, 3840, 2161))).toEqual({
        type: "image/webp",
        width: 3840,
        height: 2161,
      });
    },
  );

  it("PIC-3: reads the largest size a WebP can name", () => {
    expect(read(webp("VP8X", 0x1000000, 0x1000000))).toMatchObject({
      width: 0x1000000,
      height: 0x1000000,
    });
  });

  it.each([
    ["nothing", []],
    ["a GIF", [...Buffer.from("GIF89a"), 1, 0, 1, 0]],
    ["an SVG", [...Buffer.from('<svg xmlns="http://www.w3.org/2000/svg"/>')]],
    ["another RIFF file", [...Buffer.from("RIFF\0\0\0\0WAVEfmt ")]],
  ])("PIC-2: %s is no picture the client takes", (_, bytes) => {
    expect(read(bytes)).toBe("format");
  });

  it.each([
    ["a PNG cut short", png(10, 10).slice(0, 20)],
    [
      "a PNG without its first chunk",
      [...png(10, 10).slice(0, 12), ...Buffer.from("IDAT"), 0, 0, 0, 1, 0, 0, 0, 1],
    ],
    ["a PNG of no width", png(0, 10)],
    ["a JPEG cut short", jpeg(10, 10).slice(0, 8)],
    ["a JPEG of no height", jpeg(10, 0)],
    ["a JPEG whose segment is longer than the file", [0xff, 0xd8, 0xff, 0xe0, 0xff, 0xff, 0]],
    ["a JPEG with a segment of no length", [0xff, 0xd8, 0xff, 0xe0, 0, 0, 0xff, 0xc0]],
    [
      "a JPEG without a marker where one has to be",
      [0xff, 0xd8, ...jpegSegment(0xe0, []), 0, 0, 0],
    ],
    ["a JPEG that ends before its size", [0xff, 0xd8, 0xff, 0xd9, 0, 0]],
    [
      "a JPEG whose picture comes before its size",
      [0xff, 0xd8, ...jpegSegment(0xda, [1]), ...jpeg(9, 9).slice(2)],
    ],
    [
      "a WebP of an unknown kind",
      [...webp("VP8X", 9, 9).slice(0, 12), ...Buffer.from("ALPH"), ...Array<number>(20).fill(0)],
    ],
    ["a WebP with a wrong start of its frame", webp("VP8 ", 9, 9).with(24, 0)],
    ["a lossless WebP with a wrong signature", webp("VP8L", 9, 9).with(20, 0)],
  ])("PIC-3: the size of %s cannot be read", (_, bytes) => {
    expect(read(bytes)).toBe("unreadable");
  });

  it("reads bytes that are a part of a larger buffer", () => {
    const bytes = new Uint8Array([9, 9, ...png(3, 4)]).subarray(2);

    expect(readHeader(bytes)).toMatchObject({ width: 3, height: 4 });
  });
});
