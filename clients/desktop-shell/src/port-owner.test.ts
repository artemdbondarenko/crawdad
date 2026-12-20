import { readFileSync } from "node:fs";
import { createServer, type AddressInfo } from "node:net";
import { describe, expect, it } from "vitest";
import { portOwner } from "./port-owner.ts";

const ME = 1000;
const OTHER = 65534;
const HEADER =
  "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout";

/** A line of the kernel's table; 210C is port 8460. */
function line(local: string, uid: number, state = "0A"): string {
  return `   0: ${local} 00000000:0000 ${state} 00000000:00000000 00:00000000 00000000  ${uid}        0 1 1`;
}

/** The answer for port 8460 with these lines in the two tables. */
function owner(tcp: string[], tcp6: string[] = []): string {
  const files: Record<string, string> = {
    "/proc/net/tcp": [HEADER, ...tcp, ""].join("\n"),
    "/proc/net/tcp6": [HEADER, ...tcp6, ""].join("\n"),
  };
  return portOwner(8460, ME, (path) => files[path] ?? "");
}

function failWith(code: string): never {
  throw Object.assign(new Error(code), { code });
}

describe("portOwner", () => {
  it.each([
    ["127.0.0.1", "0100007F:210C"],
    ["0.0.0.0", "00000000:210C"],
  ])("APP-9: tells the owner of a listener on %s", (_, local) => {
    expect(owner([line(local, ME)])).toBe("own");
    expect(owner([line(local, OTHER)])).toBe("other");
  });

  it.each([
    ["::ffff:127.0.0.1", "0000000000000000FFFF00000100007F:210C"],
    ["::ffff:0.0.0.0", "0000000000000000FFFF000000000000:210C"],
    ["::", "00000000000000000000000000000000:210C"],
  ])("APP-9: tells the owner of a listener on %s", (_, local) => {
    expect(owner([], [line(local, ME)])).toBe("own");
    expect(owner([], [line(local, OTHER)])).toBe("other");
  });

  it("APP-9: takes a port shared with another user for the port of another user", () => {
    expect(owner([line("0100007F:210C", ME)], [line("0".repeat(32) + ":210C", OTHER)])).toBe(
      "other",
    );
  });

  it("APP-9: passes over other ports, other addresses and sockets that do not listen", () => {
    const passedOver = [
      line("0100007F:210D", OTHER),
      line("0201A8C0:210C", OTHER),
      line("0100007F:210C", OTHER, "01"),
    ];

    expect(owner(passedOver)).toBe("none");
    expect(owner([...passedOver, line("0100007F:210C", ME)])).toBe("own");
  });

  it("APP-9: does not know the owner when a table cannot be read", () => {
    expect(portOwner(8460, ME, () => failWith("EACCES"))).toBe("unknown");
    expect(portOwner(8460, ME, () => failWith("ENOENT"))).toBe("unknown");
    const noAccessTo6 = (path: string): string =>
      path.endsWith("6") ? failWith("EACCES") : line("0100007F:210C", ME);
    expect(portOwner(8460, ME, noAccessTo6)).toBe("unknown");
  });

  it("APP-9: manages without IPv6 in the kernel", () => {
    const only4 = (path: string): string =>
      path.endsWith("6") ? failWith("ENOENT") : line("0100007F:210C", ME);

    expect(portOwner(8460, ME, only4)).toBe("own");
  });

  it.runIf(process.platform === "linux")("APP-9: finds a real listener of this user", async () => {
    const server = createServer();
    await new Promise<void>((listening) => server.listen(0, "127.0.0.1", listening));
    const { port } = server.address() as AddressInfo;
    const uid = process.getuid?.() ?? -1;
    const read = (path: string): string => readFileSync(path, "utf8");

    expect(portOwner(port, uid, read)).toBe("own");
    expect(portOwner(port, uid + 1, read)).toBe("other");

    await new Promise((closed) => server.close(closed));
    expect(portOwner(port, uid, read)).toBe("none");
  });
});
