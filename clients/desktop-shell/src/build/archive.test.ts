import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterAll, describe, expect, it } from "vitest";
import { archiveCommand, sha256Of } from "./archive.ts";

const folder = mkdtempSync(join(tmpdir(), "crawdad-archive-"));

afterAll(() => {
  rmSync(folder, { recursive: true });
});

describe("archiveCommand", () => {
  it("APP-22: packs the app on Linux into a tar.gz next to its folder", () => {
    expect(archiveCommand("/out/crawdad-desktop-linux-x64", "linux")).toEqual({
      file: "/out/crawdad-desktop-linux-x64.tar.gz",
      command: "tar",
      args: [
        "-c",
        "-z",
        "-f",
        "/out/crawdad-desktop-linux-x64.tar.gz",
        "-C",
        "/out",
        "crawdad-desktop-linux-x64",
      ],
    });
  });

  it("APP-22: packs the app on Windows into a zip with its own tar", () => {
    expect(archiveCommand("/out/crawdad-desktop-win32-x64", "win32")).toMatchObject({
      file: "/out/crawdad-desktop-win32-x64.zip",
      command: "tar",
      args: expect.arrayContaining(["-a", "/out/crawdad-desktop-win32-x64.zip"]) as unknown,
    });
  });

  it("APP-22: packs the app on macOS with ditto, which keeps its signature", () => {
    expect(archiveCommand("/out/crawdad-desktop-darwin-arm64", "darwin")).toEqual({
      file: "/out/crawdad-desktop-darwin-arm64.zip",
      command: "ditto",
      args: [
        "-c",
        "-k",
        "--keepParent",
        "/out/crawdad-desktop-darwin-arm64",
        "/out/crawdad-desktop-darwin-arm64.zip",
      ],
    });
  });

  it.runIf(process.platform === "linux")("APP-22: makes an archive that holds the app", () => {
    const app = join(folder, "crawdad-desktop-linux-x64");
    mkdirSync(app);
    writeFileSync(join(app, "crawdad-desktop"), "app");
    const { file, command, args } = archiveCommand(app, "linux");

    execFileSync(command, args);

    expect(
      execFileSync("tar", ["-t", "-z", "-f", file], { encoding: "utf8" }).split("\n"),
    ).toContain("crawdad-desktop-linux-x64/crawdad-desktop");
  });
});

describe("sha256Of", () => {
  it("APP-22: gives the SHA-256 of a file", async () => {
    const file = join(folder, "abc");
    writeFileSync(file, "abc");

    expect(await sha256Of(file)).toBe(
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
    );
  });
});
