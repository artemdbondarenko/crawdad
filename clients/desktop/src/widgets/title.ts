import { appTitle } from "@crawdad/shared";
import { Widget } from "./widget";

/** `title`: the name of the page. */
export class TitleWidget extends Widget {
  protected build(): void {
    const heading = this.ownerDocument.createElement("h1");
    heading.textContent = appTitle("desktop");
    this.append(heading);
  }
}
