import type { PictureType } from "./header";
import type { Decoded, Drawable, Drawing, Surface } from "./prepare";

/** How good a picture made smaller stays, for the formats that lose something. */
const QUALITY = 0.92;

/** The drawing of the browser, whose surfaces can be put on the page. */
interface CanvasDrawing extends Drawing {
  surface(width: number, height: number): CanvasSurface;
}

/** Decodes and draws with the canvas of the page: its policy lets it show no `blob:` and no `data:`. */
export function browserDrawing(doc: Document): CanvasDrawing {
  return {
    decode: (blob) => createImageBitmap(blob),
    surface: (width, height) => new CanvasSurface(doc, width, height),
  };
}

class CanvasSurface implements Surface {
  readonly canvas: HTMLCanvasElement;
  private readonly context: CanvasRenderingContext2D;

  constructor(
    doc: Document,
    readonly width: number,
    readonly height: number,
  ) {
    this.canvas = doc.createElement("canvas");
    this.canvas.width = width;
    this.canvas.height = height;
    const context = this.canvas.getContext("2d");
    if (!context) throw new Error("The browser draws no pictures");
    this.context = context;
    this.context.imageSmoothingQuality = "high";
  }

  fill(colour: string): void {
    this.context.fillStyle = colour;
    this.context.fillRect(0, 0, this.width, this.height);
  }

  draw(source: Drawable): void {
    this.context.drawImage(source as Decoded & ImageBitmap, 0, 0, this.width, this.height);
  }

  pixels(): Uint8ClampedArray {
    return this.context.getImageData(0, 0, this.width, this.height).data;
  }

  encode(type: PictureType): Promise<Blob | null> {
    return new Promise((resolve) => {
      this.canvas.toBlob(resolve, type, QUALITY);
    });
  }
}
