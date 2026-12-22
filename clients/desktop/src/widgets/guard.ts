import { scrollersOf } from "./scroll";

/** How long a button does nothing after it has appeared, changed or moved (`UI-39`). */
export const PAUSE_MS = 500;

/** A smaller shift is rounding, not a move. */
const SAME_PLACE_PX = 1;

/** Where a button was when it was last looked at. */
interface Place {
  readonly left: number;
  readonly top: number;
  /** How far everything around the button is scrolled. */
  readonly scrolledLeft: number;
  readonly scrolledTop: number;
  readonly scrollers: ReadonlyMap<Element, Scroll>;
}

interface Scroll {
  readonly top: number;
  readonly furthest: number;
}

/** An action the owner takes with a button; a button drawn anew for the same action goes on with its time. */
interface Action {
  /** Weak, so that a button that was drawn anew or left the page for good can go. */
  button: WeakRef<HTMLButtonElement>;
  /** Since when the button can be pressed where it is; undefined while it cannot be pressed at all. */
  since: number | undefined;
  place: Place | undefined;
}

/**
 * Keeps a click meant for something else from pressing a button that allows, sends or stops (`UI-39`): for a
 * moment after the button has appeared, has become enabled or was moved, pressing it does nothing. The owner's own
 * scrolling moves nothing in this sense.
 *
 * It looks at the buttons before the page is painted, after everything that can change them, and once more when a
 * button is pressed, so a move nobody told of holds the button back too.
 */
export class ButtonGuard {
  private readonly actions = new Map<string, Action>();
  private frame: number | undefined;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(
    private readonly view: Window,
    private readonly pauseMs = PAUSE_MS,
  ) {}

  /** Guards `button`, which takes the action `key`. Call it before adding listeners of its own. */
  hold(button: HTMLButtonElement, key: string): void {
    const action = this.actions.get(key);
    if (action) action.button = new WeakRef(button);
    else this.actions.set(key, { button: new WeakRef(button), since: undefined, place: undefined });
    button.addEventListener("click", (event) => {
      this.look();
      if (!this.isHeld(this.actions.get(key))) return;
      event.preventDefault();
      event.stopImmediatePropagation();
    });
    this.changed();
  }

  /** The button of `key` does something else from now on, so its time starts anew. */
  renew(key: string): void {
    const action = this.actions.get(key);
    if (action) action.since = undefined;
    this.changed();
  }

  /** Something on the page may have changed: looks at the buttons before the next paint. */
  changed(): void {
    this.frame ??= this.view.requestAnimationFrame(() => {
      this.frame = undefined;
      this.look();
    });
  }

  private look(): void {
    const now = this.view.performance.now();
    let next: number | undefined;
    for (const [key, action] of this.actions) {
      const button = action.button.deref();
      if (!button) {
        this.actions.delete(key);
        continue;
      }
      if (!button.isConnected || button.disabled || button.closest("[hidden]")) {
        action.since = undefined;
        action.place = undefined;
      } else {
        const place = placeOf(button);
        if (action.since === undefined || !action.place || wasMoved(action.place, place)) {
          action.since = now;
        }
        action.place = place;
      }
      const held = this.isHeld(action);
      button.toggleAttribute("data-held", held);
      if (held && action.since !== undefined) {
        next = Math.min(next ?? Infinity, action.since + this.pauseMs - now);
      }
    }
    clearTimeout(this.timer);
    if (next !== undefined) this.timer = setTimeout(() => this.look(), Math.ceil(next));
  }

  private isHeld(action: Action | undefined): boolean {
    if (action?.since === undefined) return false;
    return this.view.performance.now() - action.since < this.pauseMs;
  }
}

function placeOf(button: HTMLButtonElement): Place {
  const { left, top } = button.getBoundingClientRect();
  const scrollers = new Map<Element, Scroll>();
  let scrolledLeft = 0;
  let scrolledTop = 0;
  for (const scroller of scrollersOf(button)) {
    scrolledLeft += scroller.scrollLeft;
    scrolledTop += scroller.scrollTop;
    scrollers.set(scroller, {
      top: scroller.scrollTop,
      furthest: scroller.scrollHeight - scroller.clientHeight,
    });
  }
  return { left, top, scrolledLeft, scrolledTop, scrollers };
}

/** Whether the button is elsewhere in the window for another reason than the owner's scrolling. */
function wasMoved(before: Place, now: Place): boolean {
  const left = now.left - before.left;
  const top = now.top - before.top;
  if (!differs(left) && !differs(top)) return false;
  const leftInContent = left + now.scrolledLeft - before.scrolledLeft;
  const topInContent = top + now.scrolledTop - before.scrolledTop;
  return differs(leftInContent) || differs(topInContent) || wasPushedBack(before, now);
}

function differs(shift: number): boolean {
  return Math.abs(shift) > SAME_PLACE_PX;
}

/** Whether the browser scrolled back because there is less to scroll, as when the room around it grew. */
function wasPushedBack(before: Place, now: Place): boolean {
  return [...now.scrollers].some(([scroller, { top, furthest }]) => {
    const earlier = before.scrollers.get(scroller);
    if (!earlier) return false;
    return (
      furthest < earlier.furthest && top < earlier.top && !differs(Math.max(furthest, 0) - top)
    );
  });
}
