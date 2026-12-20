import { createHash } from "node:crypto";
import { createReadStream } from "node:fs";
import { basename, dirname } from "node:path";

export interface ArchiveCommand {
  /** The archive, next to the folder of the app. */
  file: string;
  command: string;
  args: string[];
}

/**
 * How to pack the folder of the app into the one file that is carried to another computer (APP-22):
 * `ditto` on macOS keeps the signature and the links of the bundle, Windows has `tar` with zip.
 */
export function archiveCommand(folder: string, platform: string): ArchiveCommand {
  const parent = dirname(folder);
  const name = basename(folder);
  if (platform === "darwin") {
    const file = `${folder}.zip`;
    return { file, command: "ditto", args: ["-c", "-k", "--keepParent", folder, file] };
  }
  if (platform === "win32") {
    const file = `${folder}.zip`;
    return { file, command: "tar", args: ["-a", "-c", "-f", file, "-C", parent, name] };
  }
  const file = `${folder}.tar.gz`;
  return { file, command: "tar", args: ["-c", "-z", "-f", file, "-C", parent, name] };
}

/** The SHA-256 of a file, in hexadecimal. */
export async function sha256Of(file: string): Promise<string> {
  const hash = createHash("sha256");
  for await (const chunk of createReadStream(file)) {
    hash.update(chunk as Buffer);
  }
  return hash.digest("hex");
}
