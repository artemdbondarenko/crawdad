// The service of the smoke tests: the packaged jar with the agent `fake`, in the home of the test.
import { spawn, type ChildProcess } from "node:child_process";
import { mkdirSync } from "node:fs";
import { join } from "node:path";
import type { Page } from "playwright-core";
import { env, home } from "./app.ts";

const root = join(import.meta.dirname, "../../..");
const jar = join(root, "service/target/crawdad-service-0.1.0-SNAPSHOT.jar");
const java = process.env["JAVA_HOME"] ? join(process.env["JAVA_HOME"], "bin/java") : "java";

export async function startService(): Promise<{ service: ChildProcess; address: string }> {
  mkdirSync(join(home, "run"), { mode: 0o700 });
  const service = crawdad("--agent", "fake", "--port", "0", "--workdir", home);
  return { service, address: await printed(service, /http:\/\/127\.0\.0\.1:\d+\//) };
}

function crawdad(...args: string[]): ChildProcess {
  return spawn(java, ["-jar", jar, ...args], { env, stdio: ["ignore", "pipe", "inherit"] });
}

/** Pairs the page as the owner would, with a code of the command `pair`. */
export async function pair(page: Page): Promise<void> {
  const code = page.getByLabel("Pairing code");
  await code.waitFor();
  await code.fill((await printed(crawdad("pair"), /\b\d{6}\b/)).trim());
  await page.getByRole("button", { name: "Pair this device" }).click();
  await page.getByRole("button", { name: "New chat" }).waitFor();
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
