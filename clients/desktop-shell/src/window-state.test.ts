import { describe, expect, it } from "vitest";
import { knowsPosition, placeToKeep, placeToOpen } from "./window-state.ts";

const SCREEN = { x: 0, y: 0, width: 1920, height: 1080 };
const RIGHT_SCREEN = { x: 1920, y: 0, width: 1280, height: 1024 };

describe("knowsPosition", () => {
  it.each([
    ["win32", "", {}, true],
    ["darwin", "", {}, true],
    ["linux", "", { XDG_SESSION_TYPE: "x11" }, true],
    ["linux", "x11", { XDG_SESSION_TYPE: "wayland" }, true],
    ["linux", "", { XDG_SESSION_TYPE: "wayland" }, false],
    ["linux", "auto", { WAYLAND_DISPLAY: "wayland-0" }, false],
    ["linux", "wayland", {}, false],
    ["linux", "headless", {}, false],
  ] as const)("APP-2: on %s with --ozone-platform=%j and %j: %s", (platform, ozone, env, known) => {
    expect(knowsPosition(platform, ozone, env)).toBe(known);
  });
});

describe("placeToKeep", () => {
  const bounds = { x: 10, y: 20, width: 900, height: 700 };

  it("APP-2: keeps the size and the position", () => {
    expect(placeToKeep(bounds, true, true)).toEqual({ ...bounds, maximized: true });
  });

  it("APP-2: keeps only the size under Wayland", () => {
    expect(placeToKeep(bounds, false, false)).toEqual({
      width: 900,
      height: 700,
      maximized: false,
    });
  });
});

describe("placeToOpen", () => {
  it("APP-2: opens where the window was", () => {
    const kept = { x: 2000, y: 100, width: 900, height: 700, maximized: true };

    expect(placeToOpen(kept, [SCREEN, RIGHT_SCREEN], true)).toEqual(kept);
  });

  it("APP-2: opens in the kept size where the system puts it, when the screen is gone", () => {
    const kept = { x: 2000, y: 100, width: 900, height: 700 };

    expect(placeToOpen(kept, [SCREEN], true)).toEqual({
      width: 900,
      height: 700,
      maximized: false,
    });
    expect(placeToOpen({ ...kept, x: 1850 }, [SCREEN], true)).not.toHaveProperty("x");
    expect(placeToOpen({ ...kept, x: 1820 }, [SCREEN], true)).toHaveProperty("x", 1820);
  });

  it("APP-2: does not use a kept position under Wayland", () => {
    expect(placeToOpen({ x: 10, y: 10, width: 900, height: 700 }, [SCREEN], false)).toEqual({
      width: 900,
      height: 700,
      maximized: false,
    });
  });

  it.each([
    undefined,
    null,
    "900x700",
    {},
    { width: 900 },
    { width: 900, height: 10 },
    { width: 900, height: 99999 },
    { width: 900.5, height: 700 },
    { width: "900", height: "700" },
  ])("APP-2: opens in the usual size after %j", (kept) => {
    expect(placeToOpen(kept, [SCREEN], true)).toBeUndefined();
  });

  it("APP-2: leaves out a position that is not a number", () => {
    const kept = { x: "10", y: 10, width: 900, height: 700 };

    expect(placeToOpen(kept, [SCREEN], true)).not.toHaveProperty("x");
  });
});
