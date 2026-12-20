import type { Rectangle } from "electron";

export interface WindowPlace {
  width: number;
  height: number;
  x?: number;
  y?: number;
  maximized?: boolean;
}

const SMALLEST = 300;
const LARGEST = 20_000;
/** At least this much of a saved window must be on a screen, or it opens where the system puts it. */
const VISIBLE = 100;

/**
 * Whether the system tells an app where its window is (APP-2): not under Wayland, which Electron uses
 * by itself when the session is a Wayland one, nor without a screen at all.
 */
export function knowsPosition(
  platform: NodeJS.Platform,
  ozonePlatform: string,
  env: NodeJS.ProcessEnv,
): boolean {
  if (platform !== "linux" || ozonePlatform === "x11") {
    return true;
  }
  if (ozonePlatform !== "" && ozonePlatform !== "auto") {
    return false;
  }
  return env["XDG_SESSION_TYPE"] !== "wayland" && env["WAYLAND_DISPLAY"] === undefined;
}

/** The size and place to keep, from the window as the owner left it. */
export function placeToKeep(
  bounds: Rectangle,
  maximized: boolean,
  withPosition: boolean,
): WindowPlace {
  const { width, height, x, y } = bounds;
  return withPosition ? { width, height, x, y, maximized } : { width, height, maximized };
}

/**
 * Where to open the window: the kept size, and the kept position while a screen still shows enough of
 * it. Anything odd in the file is left out.
 */
export function placeToOpen(
  kept: unknown,
  screens: readonly Rectangle[],
  withPosition: boolean,
): WindowPlace | undefined {
  if (typeof kept !== "object" || kept === null) {
    return undefined;
  }
  const { width, height, x, y, maximized } = kept as Record<string, unknown>;
  if (!isSize(width) || !isSize(height)) {
    return undefined;
  }
  const place: WindowPlace = { width, height, maximized: maximized === true };
  if (withPosition && Number.isInteger(x) && Number.isInteger(y)) {
    const window = { width, height, x: x as number, y: y as number };
    if (screens.some((screen) => overlaps(window, screen))) {
      Object.assign(place, { x, y });
    }
  }
  return place;
}

function isSize(value: unknown): value is number {
  return Number.isInteger(value) && (value as number) >= SMALLEST && (value as number) <= LARGEST;
}

function overlaps(window: Rectangle, screen: Rectangle): boolean {
  const width =
    Math.min(window.x + window.width, screen.x + screen.width) - Math.max(window.x, screen.x);
  const height =
    Math.min(window.y + window.height, screen.y + screen.height) - Math.max(window.y, screen.y);
  return width >= VISIBLE && height >= VISIBLE;
}
