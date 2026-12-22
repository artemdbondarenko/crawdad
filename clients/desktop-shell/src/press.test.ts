import { EventEmitter } from "node:events";
import type { WebContents } from "electron";
import { describe, expect, it } from "vitest";
import { Presses } from "./press.ts";

function watched() {
  const clock = { time: 5_000 };
  const contents = new EventEmitter();
  const presses = new Presses(() => clock.time);
  presses.watch(contents as unknown as WebContents);
  const key = (name: string, type = "keyDown", isAutoRepeat = false): void => {
    contents.emit("before-input-event", {}, { type, key: name, isAutoRepeat });
  };
  const input = (type: string, button?: string): void => {
    contents.emit("input-event", {}, button ? { type, button } : { type });
  };
  return { presses, clock, key, input };
}

describe("Presses", () => {
  it("APP-13: knows no press before the owner makes one", () => {
    expect(watched().presses.takeForLink()).toBe(false);
  });

  it("APP-13: takes a click, a tap, Enter and Space for a press", () => {
    for (const press of [
      ({ input }: ReturnType<typeof watched>) => {
        input("mouseUp", "left");
      },
      ({ input }: ReturnType<typeof watched>) => {
        input("gestureTap");
      },
      ({ key }: ReturnType<typeof watched>) => {
        key("Enter");
      },
      ({ key }: ReturnType<typeof watched>) => {
        key(" ");
      },
    ]) {
      const window = watched();
      press(window);
      expect(window.presses.takeForLink()).toBe(true);
    }
  });

  it("APP-13: takes nothing else for a press", () => {
    const { presses, input, key } = watched();

    input("mouseMove");
    input("mouseDown", "left");
    input("mouseUp", "right");
    input("mouseWheel");
    key("a");
    key("Enter", "keyUp");
    key("Enter", "keyDown", true);

    expect(presses.takeForLink()).toBe(false);
  });

  it("APP-13: forgets a press after a second", () => {
    const { presses, clock, input } = watched();

    input("mouseUp", "left");
    clock.time += 1_001;
    expect(presses.takeForLink()).toBe(false);
    input("mouseUp", "left");
    clock.time += 1_000;
    expect(presses.takeForLink()).toBe(true);
  });

  it("APP-13: gives one link for one press", () => {
    const { presses, input } = watched();

    expect(presses.takeForLink()).toBe(false);
    input("mouseUp", "left");
    expect(presses.takeForLink()).toBe(true);
    expect(presses.takeForLink()).toBe(false);
    input("mouseUp", "left");
    expect(presses.takeForLink()).toBe(true);
  });

  it("APP-12: gives the microphone once for one press, within a second of it", () => {
    const { presses, clock, input } = watched();

    expect(presses.takeForMicrophone()).toBe(false);
    input("mouseUp", "left");
    clock.time += 1_000;
    expect(presses.takeForMicrophone()).toBe(true);
    expect(presses.takeForMicrophone()).toBe(false);
    input("mouseUp", "left");
    clock.time += 1_001;
    expect(presses.takeForMicrophone()).toBe(false);
  });

  it("APP-12, APP-13: counts a press for the microphone and for a link apart", () => {
    const { presses, input } = watched();

    input("mouseUp", "left");

    expect(presses.takeForLink()).toBe(true);
    expect(presses.takeForMicrophone()).toBe(true);
    expect(presses.takeForLink()).toBe(false);
  });
});
