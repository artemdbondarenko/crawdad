// What the smoke tests share: the test build of the app, started by Playwright in a home of its own.
import type { ChildProcess } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { _electron, type ElectronApplication, type Page } from "playwright-core";

const executable = join(
  import.meta.dirname,
  `../dist/test/crawdad-desktop-linux-${process.arch}/crawdad-desktop`,
);

/** Everything a test writes goes here; the path is short because of the control socket. */
export const home = mkdtempSync(join(tmpdir(), "crawdad-smoke-"));

export const env: Record<string, string> = {
  PATH: process.env["PATH"] ?? "",
  HOME: home,
  XDG_CONFIG_HOME: join(home, "config"),
  XDG_DATA_HOME: join(home, "data"),
  XDG_RUNTIME_DIR: join(home, "run"),
};

let openProcess: ChildProcess | undefined;

export async function openApp(
  address: string,
  language: Record<string, string> = {},
): Promise<{ app: ElectronApplication; page: Page }> {
  const app = await _electron.launch({
    executablePath: executable,
    args: [
      "--address",
      address,
      "--ozone-platform=headless",
      "--ozone-override-screen-size=1280,800",
      // A microphone and a camera Chromium plays itself. Not the switch that also answers for them.
      "--use-fake-device-for-media-stream",
    ],
    // Playwright turns the sandbox off without this.
    chromiumSandbox: true,
    env: { ...env, ...language },
    timeout: 60_000,
  });
  openProcess = app.process();
  const page = await app.firstWindow();
  page.setDefaultTimeout(15_000);
  return { app, page };
}

export async function closeApp(app: ElectronApplication): Promise<void> {
  await app.close();
  openProcess = undefined;
}

/** For the end of a file of tests: stops an app that a failed test left open, and deletes its files. */
export function cleanUp(): void {
  openProcess?.kill();
  rmSync(home, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
}
