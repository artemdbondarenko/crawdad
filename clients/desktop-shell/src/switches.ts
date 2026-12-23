/** What a refused option would do: open a debugging port, turn off a protection or send names elsewhere. */
export type Effect = "debugging" | "sandbox" | "sites" | "certificates" | "names";

export interface RefusedSwitch {
  /** The option as Chromium writes it, such as `--no-sandbox`. */
  option: string;
  effect: Effect;
}

/** Options of Chromium and Node.js the app does not start with (APP-16), by what they would do. */
const REFUSED: Record<Effect, readonly string[]> = {
  debugging: [
    "remote-debugging-port",
    "remote-debugging-pipe",
    "remote-debugging-address",
    "inspect",
    "inspect-brk",
    "inspect-brk-node",
    "inspect-port",
    "inspect-wait",
    "debug-port",
  ],
  sandbox: [
    "no-sandbox",
    "no-zygote",
    "no-zygote-sandbox",
    "disable-setuid-sandbox",
    "disable-namespace-sandbox",
    "disable-seccomp-filter-sandbox",
    "disable-gpu-sandbox",
    "single-process",
  ],
  sites: ["disable-web-security", "disable-site-isolation-trials"],
  certificates: [
    "ignore-certificate-errors",
    "ignore-certificate-errors-spki-list",
    "allow-insecure-localhost",
  ],
  names: [
    "host-resolver-rules",
    "host-rules",
    "proxy-server",
    "proxy-pac-url",
    "proxy-auto-detect",
  ],
};

/** What Playwright starts the app with; only the test build takes it (ADR-0015, decision 7). */
const FOR_TESTS: readonly string[] = ["inspect", "remote-debugging-port"];

/**
 * Why the app must not start with these arguments, or undefined when it may. Chromium also takes an
 * option with one dash, on Windows with a slash, in any case of letters there.
 */
export function refusedSwitch(
  args: readonly string[],
  testBuild: boolean,
): RefusedSwitch | undefined {
  for (const arg of args) {
    const name = /^(?:--?|\/)([^=]+)/.exec(arg)?.[1]?.toLowerCase();
    if (testBuild && name !== undefined && FOR_TESTS.includes(name)) {
      continue;
    }
    for (const [effect, names] of Object.entries(REFUSED) as [Effect, readonly string[]][]) {
      if (name !== undefined && names.includes(name)) {
        return { option: `--${name}`, effect };
      }
    }
  }
  return undefined;
}
