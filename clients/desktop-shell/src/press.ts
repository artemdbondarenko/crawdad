import type { WebContents } from "electron";

/** How long after a press the page may still use it, in milliseconds. */
const RIGHT_AFTER = 1_000;

/**
 * The owner's presses in the window. Electron passes on every link a page opens and every request for the
 * microphone, also without a press and many for one, so the app watches the input itself (APP-12, APP-13).
 */
export class Presses {
  private last = -Infinity;
  private linkOpened = false;
  private microphoneGiven = false;
  private readonly now: () => number;

  /** @param now a clock that never goes back, in milliseconds */
  constructor(now: () => number) {
    this.now = now;
  }

  watch(contents: WebContents): void {
    contents.on("input-event", (_event, input) => {
      // A click reaches the page when the button goes up; the right button opens the menu.
      const button = "button" in input ? input.button : undefined;
      if (input.type === "gestureTap" || (input.type === "mouseUp" && button !== "right")) {
        this.record();
      }
    });
    contents.on("before-input-event", (_event, input) => {
      if (input.type === "keyDown" && !input.isAutoRepeat && ["Enter", " "].includes(input.key)) {
        this.record();
      }
    });
  }

  /** Whether a link may open now: right after a press, and one for each. */
  takeForLink(): boolean {
    const mayOpen = !this.linkOpened && this.isRecent();
    this.linkOpened ||= mayOpen;
    return mayOpen;
  }

  /** Whether the page may have the microphone now: right after a press, and once for each. */
  takeForMicrophone(): boolean {
    const mayListen = !this.microphoneGiven && this.isRecent();
    this.microphoneGiven ||= mayListen;
    return mayListen;
  }

  private isRecent(): boolean {
    return this.now() - this.last <= RIGHT_AFTER;
  }

  private record(): void {
    this.last = this.now();
    this.linkOpened = false;
    this.microphoneGiven = false;
  }
}
