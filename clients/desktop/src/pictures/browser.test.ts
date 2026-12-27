import { afterEach, describe, expect, it, vi } from "vitest";
import { browserDrawing } from "./browser";

const context = {
  fillStyle: "",
  imageSmoothingQuality: "low",
  fillRect: vi.fn(),
  drawImage: vi.fn(),
  getImageData: vi.fn(() => ({ data: new Uint8ClampedArray([1, 2, 3, 4]) })),
};

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("drawing in the browser", () => {
  it("PIC-5: draws the whole picture over the whole canvas and gives its pixels and file back", async () => {
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(context as never);
    const toBlob = vi
      .spyOn(HTMLCanvasElement.prototype, "toBlob")
      .mockImplementation((done, type) => done(new Blob(["file"], { type: type ?? "" })));
    const picture = { width: 20, height: 10 };
    const surface = browserDrawing(document).surface(4, 2);

    surface.fill("#ffffff");
    surface.draw(picture);

    expect(context.imageSmoothingQuality).toBe("high");
    expect(context.fillStyle).toBe("#ffffff");
    expect(context.fillRect).toHaveBeenCalledWith(0, 0, 4, 2);
    expect(context.drawImage).toHaveBeenCalledWith(picture, 0, 0, 4, 2);
    expect([...surface.pixels()]).toEqual([1, 2, 3, 4]);
    expect(context.getImageData).toHaveBeenCalledWith(0, 0, 4, 2);
    expect((await surface.encode("image/webp"))?.type).toBe("image/webp");
    const canvas = toBlob.mock.contexts[0] as HTMLCanvasElement;
    expect([canvas.width, canvas.height]).toEqual([4, 2]);
  });

  it("PIC-3: decodes with the browser", async () => {
    const bitmap = { width: 1, height: 1, close: vi.fn() };
    const decode = vi.fn(() => Promise.resolve(bitmap));
    vi.stubGlobal("createImageBitmap", decode);
    const file = new Blob(["file"]);

    expect(await browserDrawing(document).decode(file)).toBe(bitmap);
    expect(decode).toHaveBeenCalledWith(file);
  });

  it("says so when there is no canvas", () => {
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(null);

    expect(() => browserDrawing(document).surface(1, 1)).toThrow("The browser draws no pictures");
  });
});
