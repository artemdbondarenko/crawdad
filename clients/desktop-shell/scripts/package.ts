// Puts the built main process and the runtime of Electron together into dist/, for the operating
// system and architecture this runs on (APP-22). With --test: the test build, into dist/test/.
import {
  copyFileSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { execFileSync } from "node:child_process";
import { flipFuses } from "@electron/fuses";
import { packager } from "@electron/packager";
import { archiveCommand, sha256Of } from "../src/build/archive.ts";
import {
  appManifest,
  fuseConfig,
  fusesOf,
  packagerOptions,
  requireLicenseFiles,
} from "../src/build/package-options.ts";

const root = join(import.meta.dirname, "..");
const testBuild = process.argv.includes("--test");
const out = join(root, testBuild ? "dist/test" : "dist");
const require = createRequire(import.meta.url);

function readJson<T>(path: string): T {
  return JSON.parse(readFileSync(path, "utf8")) as T;
}

const { version } = readJson<{ version: string }>(join(root, "package.json"));
const source = mkdtempSync(join(tmpdir(), "crawdad-desktop-"));
try {
  copyFileSync(join(out, "main/main.js"), join(source, "main.js"));
  writeFileSync(join(source, "package.json"), JSON.stringify(appManifest(version)));
  const folders = await packager(
    packagerOptions({
      source,
      out,
      platform: process.platform,
      arch: process.arch,
      electronVersion: readJson<{ version: string }>(require.resolve("electron/package.json"))
        .version,
      checksums: readJson<Record<string, string>>(require.resolve("electron/checksums.json")),
    }),
  );
  for (const folder of folders) {
    requireLicenseFiles(folder, readdirSync(folder));
    await flipFuses(
      fusesOf(folder, process.platform),
      fuseConfig(testBuild, process.platform, process.arch),
    );
    console.log(`Built the desktop app: ${folder}`);
    if (!testBuild) {
      // The one file to carry to another computer, and the sum to compare there first.
      const archive = archiveCommand(folder, process.platform);
      rmSync(archive.file, { force: true });
      execFileSync(archive.command, archive.args, { stdio: "inherit" });
      console.log(`SHA-256 ${await sha256Of(archive.file)}  ${archive.file}`);
    }
  }
} finally {
  rmSync(source, { recursive: true, force: true });
}
