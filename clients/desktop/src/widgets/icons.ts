const SVG = "http://www.w3.org/2000/svg";

/** Widget icons, drawn in a square of 16 in the colour of the text. */
const PATHS = {
  send: "M8 2.5 3 7.5l1.4 1.4L7 6.3V13.5h2V6.3l2.6 2.6L13 7.5z",
  stop: "M4 4h8v8H4z",
  more: "M3 6.6a1.4 1.4 0 1 0 0 2.8 1.4 1.4 0 0 0 0-2.8zM8 6.6a1.4 1.4 0 1 0 0 2.8 1.4 1.4 0 0 0 0-2.8zM13 6.6a1.4 1.4 0 1 0 0 2.8 1.4 1.4 0 0 0 0-2.8z",
  remove: "M4.4 3 3 4.4 6.6 8 3 11.6 4.4 13 8 9.4l3.6 3.6 1.4-1.4L9.4 8 13 4.4 11.6 3 8 6.6z",
  pin: "M5 1.5h6v1.5l-1 .8v3.4l2 1.8v1.5H8.75V14.5h-1.5V10.5H4V9l2-1.8V3.8l-1-.8z",
  terminal:
    "M2 1.5h12a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2zM1.5 4v8.5a.5.5 0 0 0 .5.5h12a.5.5 0 0 0 .5-.5V4zM4 5.5 7 8.5 4 11.5 3 10.5 5 8.5 3 6.5zM8 10h4v1.5H8z",
  unfold: "M3.4 5 2 6.4l6 6 6-6L12.6 5 8 9.6z",
  foldLeft: "M11 3.4 9.6 2l-6 6 6 6 1.4-1.4L6.4 8z",
  foldRight: "M5 3.4 6.4 2l6 6-6 6L5 12.6 9.6 8z",
  microphone:
    "M8 1.5a2 2 0 0 0-2 2v4a2 2 0 0 0 4 0v-4a2 2 0 0 0-2-2zM3.5 7.5a4.5 4.5 0 0 0 3.75 4.4V14.5h1.5v-2.6A4.5 4.5 0 0 0 12.5 7.5H11a3 3 0 0 1-6 0z",
} as const;

export type Icon = keyof typeof PATHS;

/** The picture alone; a screen reader passes over it. */
export function pictureOf(doc: Document, icon: Icon): SVGSVGElement {
  const picture = doc.createElementNS(SVG, "svg");
  picture.setAttribute("viewBox", "0 0 16 16");
  picture.setAttribute("aria-hidden", "true");
  const path = doc.createElementNS(SVG, "path");
  path.setAttribute("d", PATHS[icon]);
  path.setAttribute("fill", "currentColor");
  picture.append(path);
  return picture;
}

/** Makes `button` a picture; `name` stays for a screen reader and as a tooltip (`UIPKG-9`). */
export function iconButton(button: HTMLButtonElement, icon: Icon, name: string): void {
  button.setAttribute("aria-label", name);
  button.title = name;
  button.replaceChildren(pictureOf(button.ownerDocument, icon));
}
