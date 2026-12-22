import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { layerOf, loadPage, ruleFor } from "../css.test-helper";
import { MoreBelow } from "./more-below";

type Tell = (entries: Array<{ isIntersecting: boolean }>) => void;

let tell: Tell;
let watched: Element[];
let box: HTMLElement;

beforeEach(() => {
  watched = [];
  class FakeObserver {
    constructor(callback: Tell) {
      tell = callback;
    }
    observe(element: Element): void {
      watched.push(element);
    }
  }
  Object.assign(window, { IntersectionObserver: FakeObserver });
  box = document.createElement("section");
});
afterEach(() => {
  delete (window as Partial<Window & typeof globalThis>).IntersectionObserver;
});

const sign = (): HTMLElement | null => box.querySelector('[data-role="more-below"]');

describe("the sign that there is more below", () => {
  it("STYLE-7: is shown until the end of the box is in sight", () => {
    const part = document.createElement("p");
    new MoreBelow(box).fill([part], "More below ↓");
    expect([...box.children]).toEqual([part, watched[0], sign()]);
    expect(sign()?.hidden).toBe(true);
    tell([{ isIntersecting: false }]);
    expect(sign()?.hidden).toBe(false);
    tell([{ isIntersecting: false }, { isIntersecting: true }]);
    expect(sign()?.hidden).toBe(true);
  });

  it("STYLE-7: stays the same when the box is filled anew, and goes with the last part", () => {
    const more = new MoreBelow(box);
    more.fill([document.createElement("p")], "More below ↓");
    tell([{ isIntersecting: false }]);
    const before = sign();
    more.fill([document.createElement("p"), document.createElement("p")], "More below ↓");
    expect(sign()).toBe(before);
    expect(sign()?.hidden).toBe(false);
    more.fill([], "More below ↓");
    expect(box.childElementCount).toBe(0);
  });

  it("STYLE-7: is in base, where important rules win over the layout and the style", () => {
    const rule = ruleFor(loadPage(), '[data-role="more-below"]:not([hidden])');
    expect(layerOf(rule)).toBe("base");
    for (const property of ["display", "position", "visibility", "opacity"]) {
      let important = false;
      rule.walkDecls(property, (decl) => {
        important = decl.important;
      });
      expect(important, property).toBe(true);
    }
  });
});
