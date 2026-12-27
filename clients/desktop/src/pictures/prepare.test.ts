import { beforeEach, describe, expect, it, vi } from "vitest";
import { jpeg, png, webp } from "./files.test-helper";
import type { PictureType } from "./header";
import { MAX_BYTES, preparePicture, type Decoded, type Drawable, type Drawing } from "./prepare";

type Colour = [number, number, number];
const RED: Colour = [200, 30, 20];
const files = {
  "image/png": png,
  "image/jpeg": jpeg,
  "image/webp": (w: number, h: number) => webp("VP8X", w, h),
};

/** A browser whose pictures are of one colour, which their last three bytes hold. */
class StandIn implements Drawing {
  readonly encoded: string[] = [];
  open = 0;
  /** What the page reads instead of a colour that was drawn. */
  read = (colour: Colour): Colour => colour;
  /** What a file holds instead of the colour that was drawn. */
  written = (colour: Colour): Colour => colour;
  bytes = (_type: PictureType, width: number, height: number): number =>
    Math.min(1000, width * height);
  file: (type: PictureType, width: number, height: number) => number[] | null = (
    type,
    width,
    height,
  ) => files[type](width, height);
  decode = vi.fn(async (blob: Blob): Promise<Decoded> => {
    const bytes = new Uint8Array(await blob.arrayBuffer());

    this.open++;
    const [width, height] = sizeIn(bytes);
    return { width, height, colour: [...bytes.slice(-3)], close: () => this.open-- } as Decoded;
  });

  surface(width: number, height: number) {
    let colour: Colour = [255, 255, 255];
    return {
      width,
      height,
      fill: (value: string) => {
        colour = [1, 3, 5].map((at) => parseInt(value.slice(at, at + 2), 16)) as Colour;
      },
      draw: (source: Drawable) => {
        colour = (source as Drawable & { colour: Colour }).colour;
      },
      pixels: () => {
        const pixel = [...this.read(colour), 255];
        return new Uint8ClampedArray(width * height * 4).map((_, index) => pixel[index % 4] ?? 0);
      },
      encode: (type: PictureType) => {
        this.encoded.push(`${type} ${width}x${height}`);
        const start = this.file(type, width, height);
        if (!start) return Promise.resolve(null);
        const size = Math.max(this.bytes(type, width, height), start.length + 3);
        const bytes = new Uint8Array(size);
        bytes.set(start);
        bytes.set(this.written(colour), size - 3);
        return Promise.resolve(new Blob([bytes]));
      },
    };
  }
}

function sizeIn(bytes: Uint8Array): [number, number] {
  const view = new DataView(bytes.buffer);
  if (bytes[0] === 0x89) return [view.getUint32(16), view.getUint32(20)];
  if (bytes[0] === 0xff) return [view.getUint16(9), view.getUint16(7)];
  return [(view.getUint32(24, true) & 0xffffff) + 1, (view.getUint32(26, true) >>> 8) + 1];
}

let browser: StandIn;
beforeEach(() => {
  browser = new StandIn();
});

function pasted(start: number[], bytes = 0): Blob {
  const file = new Uint8Array(Math.max(bytes, start.length + 3));
  file.set(start);
  file.set(RED, file.length - 3);
  return new Blob([file], { type: "image/x-wrong" });
}

describe("preparing a picture", () => {
  it.each([
    ["image/png", png(3840, 2160)],
    ["image/jpeg", jpeg(2160, 3840)],
    ["image/webp", webp("VP8L", 1, 1)],
  ])("PIC-5: a picture within the limits stays the bytes it is, as %s", async (type, start) => {
    const file = pasted(start, type === "image/png" ? MAX_BYTES : 0);

    const ready = await preparePicture(file, browser);

    if (typeof ready === "string") throw new Error(ready);
    expect(ready).toMatchObject({ type, reduced: false });
    expect(ready.blob.type).toBe(type);
    expect(await ready.blob.arrayBuffer()).toEqual(await file.arrayBuffer());
    expect(browser.decode).not.toHaveBeenCalled();
  });

  it("PIC-2, PIC-3: refuses another format and a damaged file without decoding them", async () => {
    expect(await preparePicture(new Blob(["GIF89a"], { type: "image/png" }), browser)).toBe(
      "format",
    );
    expect(await preparePicture(new Blob([new Uint8Array(png(9, 9).slice(0, 18))]), browser)).toBe(
      "unreadable",
    );
    expect(browser.decode).not.toHaveBeenCalled();
  });

  it("PIC-3, PIC-18: refuses more than 50 megapixels without decoding them", async () => {
    expect(await preparePicture(pasted(png(60000, 60000)), browser)).toBe("too_large");
    expect(await preparePicture(pasted(png(10000, 5001)), browser)).toBe("too_large");
    expect(browser.decode).not.toHaveBeenCalled();

    expect(await preparePicture(pasted(png(10000, 5000)), browser)).toMatchObject({
      width: 3840,
      height: 1920,
    });
  });

  it.each([
    [7680, 4320, 3840, 2160],
    [1000, 5000, 768, 3840],
    [10000, 1, 3840, 1],
  ])(
    "PIC-5: makes %i x %i smaller and keeps its proportions",
    async (width, height, less, lower) => {
      const ready = await preparePicture(pasted(jpeg(width, height)), browser);

      if (typeof ready === "string") throw new Error(ready);
      expect(ready).toMatchObject({
        type: "image/jpeg",
        width: less,
        height: lower,
        reduced: true,
      });
      expect(ready.blob.type).toBe("image/jpeg");
      expect(browser.encoded).toEqual([`image/jpeg ${less}x${lower}`]);
      expect(browser.open).toBe(0);
    },
  );

  it("PIC-5: makes a file of too many bytes smaller, a PNG first as WebP", async () => {
    browser.bytes = (type, width) => (type === "image/webp" && width < 2000 ? 1000 : MAX_BYTES + 1);

    const ready = await preparePicture(pasted(png(2000, 1000), MAX_BYTES + 1), browser);

    expect(ready).toMatchObject({ type: "image/webp", width: 1500, height: 750, reduced: true });
    expect(browser.encoded).toEqual([
      "image/png 2000x1000",
      "image/webp 2000x1000",
      "image/png 1500x750",
      "image/webp 1500x750",
    ]);
  });

  it("PIC-5: takes the type of the file the browser made, not the one asked for", async () => {
    browser.file = (_, width, height) => png(width, height);

    expect(await preparePicture(pasted(webp("VP8X", 7680, 4320)), browser)).toMatchObject({
      type: "image/png",
    });
  });

  it("PIC-5: a small shift of the colours is no reason to refuse", async () => {
    browser.read = ([red, green, blue]) => [red - 1, green + 1, blue];
    browser.written = ([red, green, blue]) => [red + 2, green - 2, blue + 1];

    expect(await preparePicture(pasted(png(7680, 4320)), browser)).toMatchObject({ reduced: true });
  });

  it.each<[string, () => void]>([
    ["the page reads white for everything", () => (browser.read = () => [255, 255, 255])],
    [
      "the page reads something else",
      () => (browser.read = ([red, green, blue]) => [blue, green, red]),
    ],
    ["the file holds another picture", () => (browser.written = () => [255, 255, 255])],
    ["there is no file", () => (browser.file = () => null)],
    ["the file is no picture", () => (browser.file = () => [1, 2, 3])],
    [
      "the file has another size",
      () => (browser.file = (_, width, height) => png(width, height - 1)),
    ],
    ["no file is small enough", () => (browser.bytes = () => MAX_BYTES + 1)],
  ])("PIC-5: refuses a picture made smaller when %s", async (_, change) => {
    change();

    expect(await preparePicture(pasted(png(7680, 4320)), browser)).toBe("altered");
    expect(browser.open).toBe(0);
  });

  it("PIC-3, PIC-5: a file the browser cannot decode is refused, the pasted and the made one", async () => {
    browser.decode.mockRejectedValueOnce(new Error("damaged"));
    expect(await preparePicture(pasted(png(7680, 4320)), browser)).toBe("unreadable");

    const decode = browser.decode.getMockImplementation();
    if (!decode) throw new Error("no stand-in");
    browser.decode.mockImplementationOnce(decode).mockRejectedValueOnce(new Error("damaged"));
    expect(await preparePicture(pasted(png(7680, 4320)), browser)).toBe("altered");
    expect(browser.open).toBe(0);
  });
});
