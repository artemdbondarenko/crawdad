import { describe, expect, it } from "vitest";
import { FuseV1Options } from "@electron/fuses";
import {
  appManifest,
  fuseConfig,
  fusesOf,
  packagerOptions,
  requireLicenseFiles,
} from "./package-options.ts";

const BUILD = {
  source: "/source",
  out: "/out",
  platform: "linux",
  arch: "x64",
  electronVersion: "45.8.2",
  checksums: { "electron-v45.8.2-linux-x64.zip": "ab12" },
};

describe("packagerOptions", () => {
  it("APP-22: builds for the given system and checks the archive against the pinned checksums", () => {
    expect(packagerOptions(BUILD)).toMatchObject({
      dir: "/source",
      out: "/out",
      platform: "linux",
      arch: "x64",
      electronVersion: "45.8.2",
      download: { checksums: BUILD.checksums },
    });
  });

  it("APP-22: refuses to build from an archive without a pinned checksum", () => {
    expect(() => packagerOptions({ ...BUILD, arch: "riscv64" })).toThrow(
      "The npm package electron has no checksum of electron-v45.8.2-linux-riscv64.zip",
    );
  });
});

it("starts the app from main.js under the name of its settings folder", () => {
  expect(appManifest("1.2.3")).toEqual({
    name: "crawdad-desktop",
    version: "1.2.3",
    type: "module",
    main: "main.js",
  });
});

describe("requireLicenseFiles", () => {
  it("APP-24: accepts an app with both license files next to it", () => {
    const files = ["crawdad-desktop", "LICENSE", "LICENSES.chromium.html"];

    expect(() => requireLicenseFiles("/out/app", files)).not.toThrow();
  });

  it("APP-24: names every license file that is missing", () => {
    expect(() => requireLicenseFiles("/out/app", ["LICENSE"])).toThrow(
      "/out/app lacks license files of Electron: LICENSES.chromium.html",
    );
    expect(() => requireLicenseFiles("/out/app", [])).toThrow("LICENSE, LICENSES.chromium.html");
  });
});

describe("fuseConfig", () => {
  it("APP-16: makes the installed app no Node.js and no target for a debugger", () => {
    expect(fuseConfig(false, "linux", "x64")).toMatchObject({
      strictlyRequireAllFuses: true,
      [FuseV1Options.RunAsNode]: false,
      [FuseV1Options.EnableNodeOptionsEnvironmentVariable]: false,
      [FuseV1Options.EnableNodeCliInspectArguments]: false,
      [FuseV1Options.OnlyLoadAppFromAsar]: true,
      [FuseV1Options.GrantFileProtocolExtraPrivileges]: false,
    });
  });

  it("APP-16: leaves --inspect to the test build only", () => {
    expect(fuseConfig(true, "linux", "x64")).toMatchObject({
      [FuseV1Options.RunAsNode]: false,
      [FuseV1Options.EnableNodeCliInspectArguments]: true,
    });
  });

  it("signs the app again on Apple Silicon only", () => {
    expect(fuseConfig(false, "darwin", "arm64").resetAdHocDarwinSignature).toBe(true);
    expect(fuseConfig(false, "darwin", "x64").resetAdHocDarwinSignature).toBe(false);
    expect(fuseConfig(false, "linux", "arm64").resetAdHocDarwinSignature).toBe(false);
  });
});

describe("fusesOf", () => {
  it.each([
    ["linux", "/out/app/crawdad-desktop"],
    ["win32", "/out/app/crawdad-desktop.exe"],
    ["darwin", "/out/app/crawdad-desktop.app"],
  ])("finds the fuses of the app on %s", (platform, path) => {
    expect(fusesOf("/out/app", platform)).toBe(path);
  });
});
