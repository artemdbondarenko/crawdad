const SVG = "http://www.w3.org/2000/svg";

/** The pictures of buttons, drawn in a square of 16 in the colour of the text. */
const PATHS = {
  send: "M8 2.5 3 7.5l1.4 1.4L7 6.3V13.5h2V6.3l2.6 2.6L13 7.5z",
  stop: "M4 4h8v8H4z",
} as const;

/** Makes `button` a picture; `name` stays for a screen reader and as a tooltip (`UIPKG-9`). */
export function iconButton(
  button: HTMLButtonElement,
  icon: keyof typeof PATHS,
  name: string,
): void {
  const doc = button.ownerDocument;
  const picture = doc.createElementNS(SVG, "svg");
  picture.setAttribute("viewBox", "0 0 16 16");
  picture.setAttribute("aria-hidden", "true");
  const path = doc.createElementNS(SVG, "path");
  path.setAttribute("d", PATHS[icon]);
  path.setAttribute("fill", "currentColor");
  picture.append(path);
  button.setAttribute("aria-label", name);
  button.title = name;
  button.replaceChildren(picture);
}
