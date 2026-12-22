/**
 * The sign that there is more below (`STYLE-7`), for a box that may scroll on its own: it stays at the lower edge of
 * what is seen of the box until the end of the box comes into sight. Browsers may hide the scroll bar, and the owner
 * has to know that the buttons come after more than they see. How the sign looks is in `base`.
 */
export class MoreBelow {
  private readonly end: HTMLElement;
  private readonly sign: HTMLElement;
  private readonly seen: IntersectionObserver | undefined;

  constructor(private readonly box: HTMLElement) {
    const doc = box.ownerDocument;
    const view = doc.defaultView;
    this.end = doc.createElement("div");
    this.end.dataset["role"] = "end";
    this.sign = doc.createElement("div");
    this.sign.dataset["role"] = "more-below";
    // A screen reader goes through the box to its end anyway.
    this.sign.setAttribute("aria-hidden", "true");
    this.sign.hidden = true;
    if (view && "IntersectionObserver" in view) {
      this.seen = new view.IntersectionObserver((entries) => {
        const last = entries.at(-1);
        if (last) this.sign.hidden = last.isIntersecting;
      });
      this.seen.observe(this.end);
    }
  }

  /** Replaces what is in the box, and keeps the sign after it, which says `more`. */
  fill(parts: readonly HTMLElement[], more: string): void {
    this.sign.textContent = more;
    if (parts.length === 0) this.box.replaceChildren();
    else this.box.replaceChildren(...parts, this.end, this.sign);
  }
}
