import { FuseV1Options, FuseVersion, type FuseV1Config } from "@electron/fuses";
import type { Options } from "@electron/packager";
import { APP_NAME } from "../name.ts";

/** The license files of the Electron runtime, which stay next to the app (APP-24, ADR-0005). */
export const LICENSE_FILES: readonly string[] = ["LICENSE", "LICENSES.chromium.html"];

export interface Build {
  /** The folder with what goes into the app: the main process and its package.json. */
  source: string;
  /** Where the folder of the app is put. */
  out: string;
  platform: string;
  arch: string;
  electronVersion: string;
  /** `checksums.json` of the npm package `electron`, which `pnpm-lock.yaml` pins. */
  checksums: Record<string, string>;
}

/**
 * What the packager is asked to build. It has no checksum of its own for the archive of Electron, so
 * a build without a pinned one is refused here.
 */
export function packagerOptions(build: Build): Options {
  const archive = `electron-v${build.electronVersion}-${build.platform}-${build.arch}.zip`;
  if (!build.checksums[archive]) {
    throw new Error(`The npm package electron has no checksum of ${archive}`);
  }
  return {
    dir: build.source,
    out: build.out,
    name: APP_NAME,
    // Electron publishes an archive for this system, as the checksum above shows.
    platform: build.platform as NonNullable<Options["platform"]>,
    arch: build.arch as NonNullable<Options["arch"]>,
    electronVersion: build.electronVersion,
    download: { checksums: build.checksums },
    asar: true,
    prune: false,
    overwrite: true,
  };
}

/** The package.json inside the app. */
export function appManifest(version: string): Record<string, string> {
  return { name: APP_NAME, version, type: "module", main: "main.js" };
}

/** Fails when a license file of Electron is not among the files next to the app. */
export function requireLicenseFiles(folder: string, files: readonly string[]): void {
  const missing = LICENSE_FILES.filter((file) => !files.includes(file));
  if (missing.length > 0) {
    throw new Error(`${folder} lacks license files of Electron: ${missing.join(", ")}`);
  }
}

/**
 * The fuses of Electron, switches it keeps in its executable for this (ADR-0005, decision 4). The
 * installed app is no Node.js for whoever starts it with ELECTRON_RUN_AS_NODE, NODE_OPTIONS or
 * --inspect (APP-16); the test build keeps --inspect, which Playwright needs. Cookies stay
 * unencrypted until #169.
 */
export function fuseConfig(testBuild: boolean, platform: string, arch: string): FuseV1Config {
  return {
    version: FuseVersion.V1,
    strictlyRequireAllFuses: true,
    // Apple Silicon starts nothing whose signature no longer matches; nothing signs it after this.
    resetAdHocDarwinSignature: platform === "darwin" && arch === "arm64",
    [FuseV1Options.RunAsNode]: false,
    [FuseV1Options.EnableCookieEncryption]: false,
    [FuseV1Options.EnableNodeOptionsEnvironmentVariable]: false,
    [FuseV1Options.EnableNodeCliInspectArguments]: testBuild,
    [FuseV1Options.EnableEmbeddedAsarIntegrityValidation]: false,
    [FuseV1Options.OnlyLoadAppFromAsar]: true,
    [FuseV1Options.LoadBrowserProcessSpecificV8Snapshot]: false,
    [FuseV1Options.GrantFileProtocolExtraPrivileges]: false,
    [FuseV1Options.WasmTrapHandlers]: true,
  };
}

/** Where the fuses of the built app are: its executable, or the bundle on macOS. */
export function fusesOf(folder: string, platform: string): string {
  if (platform === "darwin") {
    return `${folder}/${APP_NAME}.app`;
  }
  return `${folder}/${APP_NAME}${platform === "win32" ? ".exe" : ""}`;
}
