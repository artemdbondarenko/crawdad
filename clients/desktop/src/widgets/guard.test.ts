import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ButtonGuard, PAUSE_MS } from "./guard";

let guard: ButtonGuard;
let scroller: HTMLElement;
let top: number;
let pressed: number;

/** A button at `top` in the window, inside something that scrolls. */
function add(key = "request r1 allow"): HTMLButtonElement {
  const button = document.createElement("button");
  button.getBoundingClientRect = () => new DOMRect(0, top, 80, 30);
  guard.hold(button, key);
  button.addEventListener("click", () => pressed++);
  scroller.replaceChildren(button);
  return button;
}

/** Tells the guard of a change and lets it look, as before the next paint. */
function paint(): void {
  guard.changed();
  vi.advanceTimersByTime(20);
}

function room(height: number, content: number): void {
  Object.defineProperty(scroller, "clientHeight", { value: height, configurable: true });
  Object.defineProperty(scroller, "scrollHeight", { value: content, configurable: true });
}

beforeEach(() => {
  vi.useFakeTimers();
  guard = new ButtonGuard(window);
  scroller = document.createElement("div");
  scroller.style.overflowY = "auto";
  document.body.replaceChildren(scroller);
  top = 100;
  pressed = 0;
});
afterEach(() => {
  vi.useRealTimers();
  document.body.replaceChildren();
});

describe("the pause of a button", () => {
  it("UI-39: a new button does nothing and looks inactive, then works", () => {
    const button = add();
    paint();
    expect(button.hasAttribute("data-held")).toBe(true);
    button.click();
    expect(pressed).toBe(0);

    vi.advanceTimersByTime(PAUSE_MS);
    expect(button.hasAttribute("data-held")).toBe(false);
    button.click();
    expect(pressed).toBe(1);
  });

  it("UI-39: a button that does something else from now on starts its time anew", () => {
    const button = add();
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    guard.renew("request r1 allow");
    button.click();
    expect(pressed).toBe(0);

    vi.advanceTimersByTime(PAUSE_MS);
    button.click();
    expect(pressed).toBe(1);
  });

  it("UI-39: holds back a press that comes before the first paint", () => {
    add().click();
    expect(pressed).toBe(0);
  });

  it("UI-39: a held press does not submit the form", () => {
    const button = add();
    const event = new MouseEvent("click", { bubbles: true, cancelable: true });
    button.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
  });

  it("UI-39: drawing the same action again goes on with its time, another action starts anew", () => {
    add();
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    add().click();
    expect(pressed).toBe(1);
    add("request r2 allow").click();
    expect(pressed).toBe(1);
  });

  it("UI-39: starts anew when the button becomes enabled or is shown", () => {
    const button = add();
    button.disabled = true;
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    button.disabled = false;
    paint();
    button.click();
    expect(pressed).toBe(0);

    vi.advanceTimersByTime(PAUSE_MS);
    scroller.hidden = true;
    paint();
    scroller.hidden = false;
    button.click();
    expect(pressed).toBe(0);
  });

  it("UI-39: starts anew when the button was moved, also when nobody told of it", () => {
    const button = add();
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    top = 160;
    button.click();
    expect(pressed).toBe(0);
    vi.advanceTimersByTime(PAUSE_MS);
    button.click();
    expect(pressed).toBe(1);
  });

  it("UI-39: guards a button that was away from the page", () => {
    const button = add();
    button.remove();
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    scroller.append(button);
    button.click();
    expect(pressed).toBe(0);
    vi.advanceTimersByTime(PAUSE_MS);
    button.click();
    expect(pressed).toBe(1);
  });

  it("UI-39: the owner's own scrolling does not hold the button back", () => {
    room(200, 1000);
    const button = add();
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    scroller.scrollTop = 60;
    top = 40;
    button.click();
    expect(pressed).toBe(1);
  });

  it("UI-39: holds the button back when the browser scrolled because there is less to scroll", () => {
    room(200, 1000);
    scroller.scrollTop = 800;
    const button = add();
    paint();
    vi.advanceTimersByTime(PAUSE_MS);
    room(300, 1000);
    scroller.scrollTop = 700;
    top = 200;
    button.click();
    expect(pressed).toBe(0);
  });
});
