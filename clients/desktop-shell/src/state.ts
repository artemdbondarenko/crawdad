import { renameSync, writeFileSync } from "node:fs";

/** What the app keeps between starts for itself, in `state.json` next to the settings it never writes. */
export interface AppState {
  window?: unknown;
  /** When the reminder to build the app again was last shown, in milliseconds since 1970. */
  reminded?: unknown;
}

/** The state from the file; a missing or broken file is an empty state. */
export function readState(file: string, readFile: (path: string) => string): AppState {
  try {
    const state: unknown = JSON.parse(readFile(file));
    return typeof state === "object" && state !== null && !Array.isArray(state) ? state : {};
  } catch {
    return {};
  }
}

/** Writes the whole file anew, so that a crash in the middle leaves the old one. */
export function writeState(file: string, state: AppState): void {
  writeFileSync(`${file}.new`, JSON.stringify(state), { mode: 0o600 });
  renameSync(`${file}.new`, file);
}
