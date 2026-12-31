import { beforeEach, describe, expect, it, vi } from "vitest";
import { textsOf, type ShownPicture } from "@crawdad/shared";
import {
  PictureWindow,
  TextPictures,
  pictureProblem,
  picturesElement,
  thumbnailSize,
} from "./picture-view";

const texts = textsOf("en");
const picture = (width: number, height: number, id = "1"): ShownPicture => ({
  address: `/pictures/s1/${id}`,
  width,
  height,
});

// jsdom has no windows over the page.
beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
    this.dispatchEvent(new Event("close"));
  };
  document.body.replaceChildren();
});

describe("the pictures of a message", () => {
  it.each([
    [40, 30, 40, 30],
    [3840, 2160, 320, 180],
    [1000, 3840, 63, 240],
    [3840, 1, 320, 1],
  ])(
    "PIC-7, UI-38: a picture of %d × %d has its place before it is loaded",
    (w, h, width, height) => {
      expect(thumbnailSize(picture(w, h))).toEqual({ width, height });
      const image = picturesElement(document, texts, [picture(w, h)], vi.fn()).querySelector("img");
      expect(image?.getAttribute("width")).toBe(String(width));
      expect(image?.getAttribute("height")).toBe(String(height));
      expect(image?.getAttribute("src")).toBe("/pictures/s1/1");
    },
  );

  it("PIC-7: each picture is a button that opens it, in their order", () => {
    const open = vi.fn();
    const both = [picture(40, 30, "1"), picture(50, 30, "2")];
    const row = picturesElement(document, texts, both, open);
    const buttons = [...row.querySelectorAll("button")];

    expect(buttons.map((button) => button.getAttribute("aria-label"))).toEqual([
      "Open picture 1 of 2",
      "Open picture 2 of 2",
    ]);
    buttons[1]?.click();
    expect(open).toHaveBeenCalledExactlyOnceWith(both[1]);
  });

  it("PIC-7: a picture that cannot be loaded says so, and a press asks for it again", () => {
    const open = vi.fn();
    const row = picturesElement(document, texts, [picture(40, 30)], open);
    const button = row.querySelector("button") as HTMLButtonElement;
    const image = row.querySelector("img") as HTMLImageElement;
    const failed = row.querySelector('[data-role="picture-failed"]') as HTMLElement;
    expect(failed.hidden).toBe(true);

    image.dispatchEvent(new Event("error"));
    expect(failed.hidden).toBe(false);
    expect(failed.textContent).toBe("Not loaded. Press to try again.");
    // The words are the name of the button now.
    expect(button.hasAttribute("aria-label")).toBe(false);
    const asked = vi.spyOn(image, "src", "set");
    button.click();
    expect(asked).toHaveBeenCalledExactlyOnceWith("/pictures/s1/1");
    expect(open).not.toHaveBeenCalled();

    image.dispatchEvent(new Event("load"));
    expect(failed.hidden).toBe(true);
    button.click();
    expect(open).toHaveBeenCalledOnce();
  });
});

describe("the pictures of an answer", () => {
  it("PIC-28: a screen reader gets the description of the agent, or Picture", () => {
    const open = vi.fn();
    const pictures = new TextPictures(document, texts, open);
    const login = pictures.button(picture(1000, 500, "1"), "Login page");
    const nameless = pictures.button(picture(40, 30, "2"), "");

    expect(login.getAttribute("aria-label")).toBe("Login page");
    expect(nameless.getAttribute("aria-label")).toBe("Picture");
    // UI-38: its place is known before it is loaded.
    expect(login.querySelector("img")).toMatchObject({ width: 320, height: 160 });
    expect(pictures.button(picture(1000, 500, "1"), "Login page")).toBe(login);
    expect([login.lang, nameless.lang]).toEqual(["", "en"]);

    login.querySelector("img")?.dispatchEvent(new Event("error"));
    expect(login.getAttribute("aria-label")).toBe("Login page");
    expect(login.getAttribute("aria-description")).toBe("Not loaded. Press to try again.");
    expect(login.querySelector<HTMLElement>('[data-role="picture-failed"]')?.lang).toBe("en");
    login.querySelector("img")?.dispatchEvent(new Event("load"));
    expect(login.hasAttribute("aria-description")).toBe(false);
    login.click();
    expect(open).toHaveBeenCalledExactlyOnceWith(picture(1000, 500, "1"));
  });

  it("PIC-28, LANG-14: each reason is said in the language of the page", () => {
    const said = (["missing", "unsupported", "too_large", "too_many", "no_space"] as const).flatMap(
      (problem) =>
        (["en", "ru"] as const).map((language) => {
          const line = pictureProblem(document, textsOf(language), problem);
          expect(line).toMatchObject({ lang: language, dataset: { problem } });
          return line.textContent;
        }),
    );
    expect(said).toEqual([
      "Picture not shown: the file is not found or cannot be read",
      "Картинка не показана: файл не найден или не читается",
      "Picture not shown: it is not a PNG, JPEG or WebP",
      "Картинка не показана: это не PNG, JPEG и не WebP",
      "Picture not shown: it is larger than 3840 pixels or 7 MB",
      "Картинка не показана: больше 3840 пикселей или 7 МБ",
      "Picture not shown: there are too many pictures in this answer",
      "Картинка не показана: в ответе слишком много картинок",
      "Picture not shown: there is no more space for pictures of the agent",
      "Картинка не показана: для картинок агента больше нет места",
    ]);
  });
});

describe("the window with a picture", () => {
  function shown(width: number, height: number) {
    const window = new PictureWindow(document, texts);
    document.body.append(window.element);
    window.open(picture(width, height));
    const actual = window.element.querySelector<HTMLElement>('[data-role="picture-actual-size"]');
    if (!actual) throw new Error("No button");
    return { window, dialog: window.element, actual };
  }

  it("PIC-7: shows the picture and lets go of it when it is closed", () => {
    const { window, dialog, actual } = shown(40, 30);
    expect(dialog.open).toBe(true);
    expect(dialog.querySelector("img")?.getAttribute("src")).toBe("/pictures/s1/1");
    // It fits the page as it is.
    expect(actual.hidden).toBe(true);

    window.close();
    expect(dialog.open).toBe(false);
    expect(dialog.querySelector("img")).toBeNull();
    window.close();
  });

  it("PIC-7: a picture larger than the page is shown whole, and in its actual size on request", () => {
    const { window, dialog, actual } = shown(3840, 100);
    expect(actual.hidden).toBe(false);
    expect(actual.textContent).toBe("Actual size");
    expect(dialog.hasAttribute("data-actual")).toBe(false);

    actual.click();
    expect(dialog.hasAttribute("data-actual")).toBe(true);
    // The button says what a press does now.
    expect(actual.textContent).toBe("Fit to window");
    expect(actual.hasAttribute("aria-pressed")).toBe(false);
    actual.click();
    expect(dialog.hasAttribute("data-actual")).toBe(false);
    expect(actual.textContent).toBe("Actual size");

    actual.click();
    window.close();
    window.open(picture(100, 3840));
    expect(actual.hidden).toBe(false);
    expect(actual.textContent).toBe("Actual size");
    expect(dialog.hasAttribute("data-actual")).toBe(false);
  });
});
