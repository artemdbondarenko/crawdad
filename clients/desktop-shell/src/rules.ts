const SAME_SCHEME: Record<string, string> = { "ws:": "http:", "wss:": "https:" };

/**
 * Whether an address is on the service at `service`: the same scheme, name and port (APP-10). A
 * WebSocket counts as the scheme it starts from.
 */
export function isOnService(address: string, service: string): boolean {
  if (!URL.canParse(address)) {
    return false;
  }
  const url = new URL(address);
  const { protocol, host } = new URL(service);
  return (SAME_SCHEME[url.protocol] ?? url.protocol) === protocol && url.host === host;
}

/**
 * What the page may use right after a press of the owner; everything but these and the microphone is
 * refused (APP-12). The engine itself asks for these two only after a press: without one it asks for `clipboard-read` and
 * `automatic-fullscreen`. The smoke test holds it to that. The app must not refuse `fullscreen` for a
 * late press: the page would get no answer, and no full screen until it loads again.
 */
const AFTER_A_PRESS = ["clipboard-sanitized-write", "fullscreen"];

/** Where a request for a permission comes from; the engine leaves the address out for workers. */
export interface PermissionSource {
  requestingUrl?: string;
  isMainFrame: boolean;
  /** What a request for `media` asks for. */
  mediaTypes?: readonly string[];
}

export function mayUse(permission: string, source: PermissionSource, service: string): boolean {
  return (
    AFTER_A_PRESS.includes(permission) &&
    source.isMainFrame &&
    isOnService(source.requestingUrl ?? "", service)
  );
}

/**
 * Whether a request is for the microphone alone and comes from the page itself (APP-12). The engine asks
 * for it also without a press, so the caller has to look at the presses.
 */
export function asksToListen(
  permission: string,
  source: PermissionSource,
  service: string,
): boolean {
  return (
    permission === "media" &&
    source.mediaTypes?.length === 1 &&
    source.mediaTypes[0] === "audio" &&
    source.isMainFrame &&
    isOnService(source.requestingUrl ?? "", service)
  );
}

/** The address to hand to the default browser, or undefined for one that is not handed over (APP-13). */
export function externalAddress(address: string): string | undefined {
  if (!URL.canParse(address)) {
    return undefined;
  }
  const url = new URL(address);
  const isWeb = url.protocol === "http:" || url.protocol === "https:";
  return isWeb && !url.username && !url.password ? url.href : undefined;
}
