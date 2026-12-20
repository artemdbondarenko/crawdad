// Starts the service with the agent `fake` and the test build of the app, as the owner would
// (S-APP-1). Needs `./mvnw package` before it; run it with `pnpm smoke`.
import assert from "node:assert/strict";
import { spawn, type ChildProcess } from "node:child_process";
import { mkdirSync } from "node:fs";
import { join } from "node:path";
import { after, before, test } from "node:test";
import { cleanUp, closeApp, env, home, openApp } from "./app.ts";

const root = join(import.meta.dirname, "../../..");
const jar = join(root, "service/target/crawdad-service-0.1.0-SNAPSHOT.jar");
const java = process.env["JAVA_HOME"] ? join(process.env["JAVA_HOME"], "bin/java") : "java";

let service: ChildProcess;
let address: string;

before(async () => {
  mkdirSync(join(home, "run"), { mode: 0o700 });
  service = crawdad("--agent", "fake", "--port", "0", "--workdir", home);
  address = await printed(service, /http:\/\/127\.0\.0\.1:\d+\//);
});

after(() => {
  service.kill();
  cleanUp();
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

test("S-APP-1, APP-1, APP-18: pairs in the window and is still paired after a restart", async () => {
  const first = await openApp(address);
  const code = first.page.getByLabel("Pairing code");
  await code.waitFor();
  assert.equal(first.page.url(), address);

  const pair = crawdad("pair");
  await code.fill((await printed(pair, /\b\d{6}\b/)).trim());
  await first.page.getByRole("button", { name: "Pair this device" }).click();
  await first.page.getByRole("button", { name: "New chat" }).waitFor();
  await closeApp(first.app);

  const second = await openApp(address);
  await second.page.getByRole("button", { name: "New chat" }).waitFor();
  assert.equal(await second.page.getByLabel("Pairing code").isVisible(), false);
  await closeApp(second.app);
});
