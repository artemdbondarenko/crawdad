import { LEVELS_A_SECOND } from "./level";

const SVG = "http://www.w3.org/2000/svg";

/** The last three seconds, a bar for each level. */
const BARS = 3 * LEVELS_A_SECOND;
/** Units of the picture, which the CSS stretches to its place. */
const HEIGHT = 20;
const STEP = 3;
const THICK = 2;
/** What silence looks like: a flat line. */
const FLAT = 1;
/** The calm picture changes about twice a second. */
const CALM_LEVELS = Math.floor(LEVELS_A_SECOND / 2);

/**
 * How loud the microphone hears, as bars that run from right to left (`VOICE-15`). For an owner who asked the system
 * for less motion it is one bar that grows to the right and changes slowly.
 */
export class LevelGraph {
  readonly element: SVGSVGElement;
  private readonly bars: SVGRectElement[];
  private readonly calm: () => boolean;
  private levels: number[] = [];
  /** The loudest level since the calm picture last changed, and how many there were. */
  private loudest = 0;
  private waiting = 0;

  constructor(doc: Document) {
    this.element = doc.createElementNS(SVG, "svg");
    this.element.dataset["role"] = "voice-level";
    this.element.setAttribute("aria-hidden", "true");
    this.element.setAttribute("viewBox", `0 0 ${BARS * STEP} ${HEIGHT}`);
    this.element.setAttribute("preserveAspectRatio", "none");
    this.bars = Array.from({ length: BARS }, () => doc.createElementNS(SVG, "rect"));
    this.element.append(...this.bars);
    const view = doc.defaultView as (Window & { matchMedia?: Window["matchMedia"] }) | null;
    this.calm = () => view?.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false;
    this.clear();
  }

  /** Forgets what was heard. */
  clear(): void {
    this.levels = new Array<number>(BARS).fill(0);
    this.loudest = 0;
    this.waiting = 0;
    this.draw(0);
  }

  add(level: number): void {
    this.levels.push(level);
    this.levels.shift();
    this.loudest = Math.max(this.loudest, level);
    this.waiting++;
    if (this.calm() && this.waiting < CALM_LEVELS) return;
    this.draw(this.loudest);
    this.loudest = 0;
    this.waiting = 0;
  }

  private draw(level: number): void {
    const calm = this.calm();
    this.bars.forEach((bar, i) => {
      if (calm) {
        // Every bar up to the level is high, the others are flat.
        place(bar, i, i < Math.round(level * BARS) ? HEIGHT / 2 : FLAT);
      } else {
        place(bar, i, Math.max(FLAT, (this.levels[i] ?? 0) * HEIGHT));
      }
    });
  }
}

/** Geometry is in attributes, because scripts of the page write no styles (`PAGE-5`). */
function place(bar: SVGRectElement, index: number, height: number): void {
  const rounded = Math.round(height * 10) / 10;
  bar.setAttribute("x", String(index * STEP));
  bar.setAttribute("width", String(THICK));
  bar.setAttribute("y", String((HEIGHT - rounded) / 2));
  bar.setAttribute("height", String(rounded));
}
