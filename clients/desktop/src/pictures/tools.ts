import { browserDrawing } from "./browser";
import { preparePicture, type PictureRefusal, type PreparedPicture } from "./prepare";

/** What the message field does with a pasted picture; the tests have one of their own. */
export interface PictureTools {
  prepare(file: Blob): Promise<PreparedPicture | PictureRefusal>;
  /** Draws the picture whole into an element of this size. The policy of the page lets no `img` show a `blob:`. */
  draw(blob: Blob, width: number, height: number): Promise<HTMLElement>;
}

export function browserPictures(doc: Document): PictureTools {
  const drawing = browserDrawing(doc);
  return {
    prepare: (file) => preparePicture(file, drawing),
    draw: async (blob, width, height) => {
      const source = await drawing.decode(blob);
      try {
        const surface = drawing.surface(width, height);
        surface.draw(source);
        return surface.canvas;
      } finally {
        source.close();
      }
    },
  };
}
