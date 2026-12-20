import type { Failure } from "./failure.ts";

const FIRST_PAUSE = 1_000;
const LONGEST_PAUSE = 30_000;

export interface OpenerActions {
  /** Starts to open the page; the result comes as `opened` or `failed`. */
  load: () => void;
  /** Covers the page with the reason it is not open. */
  show: (failure: Failure) => void;
  hide: () => void;
  schedule: (run: () => void, milliseconds: number) => void;
}

/** Opens the page and keeps trying: after 1 second, then twice as long, up to 30 seconds (APP-7). */
export class Opener {
  private pause = FIRST_PAUSE;
  /** Grows with every attempt and every open page, so that a pause that is out of date does nothing. */
  private turn = 0;
  private waiting = false;
  private readonly actions: OpenerActions;

  constructor(actions: OpenerActions) {
    this.actions = actions;
  }

  opened(): void {
    this.pause = FIRST_PAUSE;
    this.waiting = false;
    this.turn++;
    this.actions.hide();
  }

  failed(failure: Failure): void {
    this.actions.show(failure);
    if (!failure.retry || this.waiting) {
      return;
    }
    this.waiting = true;
    const turn = ++this.turn;
    this.actions.schedule(() => {
      if (turn === this.turn) {
        this.waiting = false;
        this.actions.load();
      }
    }, this.pause);
    this.pause = Math.min(this.pause * 2, LONGEST_PAUSE);
  }
}
