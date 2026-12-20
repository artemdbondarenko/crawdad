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
