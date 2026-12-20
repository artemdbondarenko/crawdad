// Starts the service with the agent `fake` and the test build of the app, as the owner would
// (S-APP-1). Needs `./mvnw package` before it; run it with `pnpm smoke`.
import assert from "node:assert/strict";
import { spawn, type ChildProcess } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, test } from "node:test";
import { _electron, type ElectronApplication, type Page } from "playwright-core";

const root = join(import.meta.dirname, "../../..");
const jar = join(root, "service/target/crawdad-service-0.1.0-SNAPSHOT.jar");
const executable = join(
  import.meta.dirname,
  `../dist/test/crawdad-desktop-linux-${process.arch}/crawdad-desktop`,
);
const java = process.env["JAVA_HOME"] ? join(process.env["JAVA_HOME"], "bin/java") : "java";

// Everything the service and the app write goes here; the path is short because of the control socket.
const home = mkdtempSync(join(tmpdir(), "crawdad-smoke-"));
const env: Record<string, string> = {
  PATH: process.env["PATH"] ?? "",
  HOME: home,
  XDG_CONFIG_HOME: join(home, "config"),
  XDG_DATA_HOME: join(home, "data"),
  XDG_RUNTIME_DIR: join(home, "run"),
};

let service: ChildProcess;
let address: string;
let openProcess: ChildProcess | undefined;

before(async () => {
  mkdirSync(join(home, "run"), { mode: 0o700 });
  service = crawdad("--agent", "fake", "--port", "0", "--workdir", home);
  address = await printed(service, /http:\/\/127\.0\.0\.1:\d+\//);
});

after(() => {
  // Left open only by a test that failed.
  openProcess?.kill();
  service.kill();
  rmSync(home, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
});

function crawdad(...args: string[]): ChildProcess {
  return spawn(java, ["-jar", jar, ...args], { env, stdio: ["ignore", "pipe", "inherit"] });
}

/** Waits until a program prints what the pattern matches. */
function printed(program: ChildProcess, pattern: RegExp): Promise<string> {
  return new Promise((resolve, reject) => {
    let output = "";
    program.stdout?.on("data", (chunk: Buffer) => {
      output += chunk.toString();
      const match = pattern.exec(output);
      if (match) {
        resolve(match[0]);
      }
    });
    program.on("exit", (code) => {
      reject(
        new Error(`Ended with ${String(code)} without printing ${String(pattern)}: ${output}`),
      );
    });
  });
}

async function openApp(): Promise<{ app: ElectronApplication; page: Page }> {
  const app = await _electron.launch({
    executablePath: executable,
    args: [
      "--address",
      address,
      "--ozone-platform=headless",
      "--ozone-override-screen-size=1280,800",
    ],
    // Playwright turns the sandbox off without this.
    chromiumSandbox: true,
    env,
  });
  openProcess = app.process();
  const page = await app.firstWindow();
  page.setDefaultTimeout(15_000);
  return { app, page };
}

async function close(app: ElectronApplication): Promise<void> {
  await app.close();
  openProcess = undefined;
}

test("S-APP-1, APP-1, APP-18: pairs in the window and is still paired after a restart", async () => {
  const first = await openApp();
  const code = first.page.getByLabel("Pairing code");
  await code.waitFor();
  assert.equal(first.page.url(), address);

  const pair = crawdad("pair");
  await code.fill((await printed(pair, /\b\d{6}\b/)).trim());
  await first.page.getByRole("button", { name: "Pair this device" }).click();
  await first.page.getByRole("button", { name: "New chat" }).waitFor();
  await close(first.app);

  const second = await openApp();
  await second.page.getByRole("button", { name: "New chat" }).waitFor();
  assert.equal(await second.page.getByLabel("Pairing code").isVisible(), false);
  await close(second.app);
});
