import type { Changes, ChosenFile } from "@crawdad/shared";
import { ChangedCode } from "../changed-code";
import { FileHighlighter } from "../file-highlighter";
import { oldPathLine, pathNodes } from "../file-path";
import { mark } from "./marks";
import { Widget } from "./widget";

/** The code of the chosen file, or why there is none (`VIEW-4`, `VIEW-7`); empty until one is chosen. */
export class ChangeWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly head = this.ownerDocument.createElement("div");
  private readonly message = this.ownerDocument.createElement("p");
  private readonly highlighter = new FileHighlighter();
  private code: ChangedCode | undefined;
  private drawn: ChosenFile | undefined;
  private stop: (() => void) | undefined;

  override connectedCallback(): void {
    super.connectedCallback();
    const changes = this.context?.connection.changes;
    if (!changes) return;
    this.draw(changes.changes);
    this.stop = changes.subscribe((now) => this.draw(now));
  }

  override disconnectedCallback(): void {
    super.disconnectedCallback();
    this.stop?.();
    this.stop = undefined;
  }

  protected build(): void {
    const { box, head, message } = this;
    box.dataset["role"] = "change";
    box.setAttribute("aria-label", this.texts.say("column.file"));
    head.dataset["role"] = "change-head";
    message.dataset["role"] = "changes-message";
    this.code = new ChangedCode(this.ownerDocument, this.texts);
    box.append(head, message, this.code.element);
    this.append(box);
  }

  private draw({ chosen }: Changes): void {
    this.box.hidden = !chosen;
    const { drawn, code } = this;
    if (!chosen || chosen === drawn || !code) return;
    this.drawn = chosen;
    const { path, file, lines } = chosen;

    this.head.replaceChildren(...this.about(chosen));
    const said = this.instead(chosen);
    this.message.hidden = said === undefined;
    this.message.textContent = said ?? "";
    code.element.hidden = said !== undefined;
    if (said !== undefined || !lines || !file) return;
    // After a message the code starts anew, too: there was no place of reading.
    const goesOn = path === drawn?.path && drawn.lines !== undefined;
    if (goesOn && !code.update(lines)) return;
    if (!goesOn) code.show(lines);
    void this.highlighter.colour(path, lines).then((colours) => {
      // It gives none for lines that others came after.
      if (colours) code.colour(colours);
    });
  }

  /** The path whole, the one before it, and what the code alone does not say. */
  private about({ path, file, lines }: ChosenFile): HTMLElement[] {
    const { texts } = this;
    const doc = this.ownerDocument;
    const name = mark(doc, "change-path", "");
    name.lang = "";
    name.append(...pathNodes(doc, texts, path));
    const parts = [name];
    if (!file) return parts;
    const old = oldPathLine(doc, texts, file);
    if (old) parts.push(old);
    const note = (words: string): void => void parts.push(mark(doc, "change-note", words));
    if (file.content === "line_ends") note(texts.say("change.line_ends"));
    if (file.content === "link") note(texts.say("change.link"));
    if (file.executable) {
      const isSame =
        file.content === "text" &&
        lines !== undefined &&
        lines.length > 0 &&
        lines.every(({ change }) => change === "same");
      note(texts.say(`changes.executable.${file.executable}`));
      if (isSame) note(texts.say("change.same_content"));
    }
    if (file.lossy) note(texts.say("change.lossy"));
    return parts;
  }

  /** What is said in place of the code; undefined when there is code. */
  private instead({ file, lines, failed }: ChosenFile): string | undefined {
    const { texts } = this;
    if (!file) return texts.say("change.gone");
    if (failed) return texts.say("error.change_unavailable");
    switch (file.content) {
      case "binary":
        return file.size === undefined
          ? texts.say("change.binary")
          : texts.say("change.binary_size", { count: file.size });
      case "too_large":
        return texts.say("change.too_large");
      case "not_read":
        return texts.say("change.not_read");
      default:
        if (!lines) return texts.say("change.reading");
        return lines.length === 0 ? texts.say("change.empty") : undefined;
    }
  }
}
