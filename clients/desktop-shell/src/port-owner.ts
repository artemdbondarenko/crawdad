/**
 * Whose program serves a port on 127.0.0.1: `own` — of the given user, `other` — of somebody else,
 * `none` — nobody listens, `unknown` — the system did not tell.
 */
export type PortOwner = "own" | "other" | "none" | "unknown";

/** Local addresses that take connections to 127.0.0.1, as the kernel prints them on x64 and arm64. */
const REACHED_BY_LOOPBACK = new Set([
  "0100007F", // 127.0.0.1
  "00000000", // 0.0.0.0
  "0000000000000000FFFF00000100007F", // ::ffff:127.0.0.1, how a socket of Java shows
  "0000000000000000FFFF000000000000", // ::ffff:0.0.0.0
  "00000000000000000000000000000000", // ::
]);
const LISTEN = "0A";

/**
 * Looks up the owner of a port in `/proc/net` (APP-9, Linux only). One listener of another user is
 * enough for `other`: the kernel decides which of several gets the connection.
 *
 * @param readFile reads a file; it throws as `readFileSync` does
 */
export function portOwner(
  port: number,
  uid: number,
  readFile: (path: string) => string,
): PortOwner {
  let table: string;
  try {
    table = readFile("/proc/net/tcp") + "\n" + readIfPresent("/proc/net/tcp6", readFile);
  } catch {
    return "unknown";
  }
  const owners = listeners(table, port);
  if (owners.length === 0) {
    return "none";
  }
  return owners.every((owner) => owner === String(uid)) ? "own" : "other";
}

/** A kernel without IPv6 has no table for it. */
function readIfPresent(path: string, readFile: (path: string) => string): string {
  try {
    return readFile(path);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") {
      return "";
    }
    throw error;
  }
}

/** The user ids of the sockets that listen on the port, from lines such as `0: 0100007F:210C … 0A … 1000 …`. */
function listeners(table: string, port: number): (string | undefined)[] {
  const hexPort = port.toString(16).toUpperCase().padStart(4, "0");
  return table
    .split("\n")
    .map((line) => line.trim().split(/\s+/))
    .filter(([, local, , state]) => {
      const [address = "", localPort] = local?.split(":") ?? [];
      return state === LISTEN && localPort === hexPort && REACHED_BY_LOOPBACK.has(address);
    })
    .map((fields) => fields[7]);
}
