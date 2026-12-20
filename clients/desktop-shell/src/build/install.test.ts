import { execFileSync } from "node:child_process";
import {
  chmodSync,
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { arch, tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

const here = join(import.meta.dirname, "../..");
const build = `crawdad-desktop-linux-${arch() === "arm64" ? "arm64" : "x64"}`;

let root: string;
let copy: string;

/** A copy of the script, its profile and a fake build, and a root of the system to install into. */
beforeEach(() => {
  root = mkdtempSync(join(tmpdir(), "crawdad-install-"));
  copy = join(root, "repository");
  mkdirSync(join(copy, "dist", build), { recursive: true });
  cpSync(join(here, "install-ubuntu.sh"), join(copy, "install-ubuntu.sh"));
  cpSync(join(here, "apparmor"), join(copy, "apparmor"), { recursive: true });
  for (const file of [
    "crawdad-desktop",
    "chrome_crashpad_handler",
    "LICENSE",
    "LICENSES.chromium.html",
  ]) {
    writeFileSync(join(copy, "dist", build, file), "file");
  }
  chmodSync(join(copy, "dist", build, "crawdad-desktop"), 0o775);
  mkdirSync(join(root, "etc"));
  writeFileSync(join(root, "etc/os-release"), 'NAME="Ubuntu"\nID=ubuntu\n');
});

afterEach(() => {
  rmSync(root, { recursive: true, force: true });
});

function install(): string {
  return execFileSync(join(copy, "install-ubuntu.sh"), {
    env: { PATH: process.env["PATH"], CRAWDAD_ROOT: root },
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
  });
}

function refusal(): string {
  try {
    install();
  } catch (error) {
    return String((error as { stderr: string }).stderr);
  }
  throw new Error("The script did not refuse");
}

describe.runIf(process.platform === "linux")("install-ubuntu.sh", () => {
  it("APP-23, APP-24: installs the app with its licenses, not writable by others, and its profile", () => {
    install();

    const app = join(root, "opt/crawdad");
    for (const file of ["crawdad-desktop", "LICENSE", "LICENSES.chromium.html"]) {
      expect(statSync(join(app, file)).mode & 0o022).toBe(0);
    }
    expect(statSync(join(app, "crawdad-desktop")).mode & 0o777).toBe(0o755);
    expect(readFileSync(join(root, "etc/apparmor.d/crawdad-desktop"), "utf8")).toContain(
      "profile crawdad-desktop /opt/crawdad/crawdad-desktop",
    );
    expect(
      readFileSync(join(root, "usr/share/applications/crawdad-desktop.desktop"), "utf8"),
    ).toContain("Exec=/opt/crawdad/crawdad-desktop");
  });

  it("APP-23: replaces an earlier installation as a whole", () => {
    install();
    writeFileSync(join(root, "opt/crawdad/left-over"), "old");

    install();

    expect(existsSync(join(root, "opt/crawdad/left-over"))).toBe(false);
    expect(existsSync(join(root, "opt/crawdad.old"))).toBe(false);
  });

  it("APP-23: installs nothing on another system", () => {
    writeFileSync(join(root, "etc/os-release"), "ID=fedora\n");

    expect(refusal()).toContain("Ubuntu only");
    expect(existsSync(join(root, "opt/crawdad"))).toBe(false);
  });

  it("APP-23: installs nothing without a build and keeps the installed app", () => {
    install();
    rmSync(join(copy, "dist"), { recursive: true });

    expect(refusal()).toContain("Run ./mvnw verify first");
    expect(existsSync(join(root, "opt/crawdad/crawdad-desktop"))).toBe(true);
  });

  it("APP-24: installs nothing without the license files of Electron", () => {
    rmSync(join(copy, "dist", build, "LICENSES.chromium.html"));

    expect(refusal()).toContain("lacks the license file LICENSES.chromium.html");
    expect(existsSync(join(root, "opt/crawdad"))).toBe(false);
  });
});
