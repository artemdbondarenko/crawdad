/** An address of the service, or why a text is not one. */
export type ParsedAddress = { url: string } | { problem: string };

const LOOPBACK = /^http:\/\/127\.0\.0\.1:\d{1,5}\/?$/i;
const NETWORK = /^https:\/\/[^\s/?#@:\\[\]%]+(:\d{1,5})?\/?$/i;

/**
 * Accepts `http://127.0.0.1:<port>` and `https://<name>[:<port>]` only (APP-6). The text itself is
 * checked, not what the URL parser makes of it: the parser would repair `http://127.1` or a backslash.
 */
export function parseAddress(text: string): ParsedAddress {
  if (LOOPBACK.test(text) || NETWORK.test(text)) {
    const url = URL.canParse(text) ? new URL(text) : undefined;
    if (url && url.port !== "0") {
      return { url: url.href };
    }
    return { problem: "its name or port is not valid" };
  }
  return { problem: whatIsWrong(text) };
}

function whatIsWrong(text: string): string {
  const url = URL.canParse(text) ? new URL(text) : undefined;
  if (!url || (url.protocol !== "http:" && url.protocol !== "https:")) {
    return "it is not an http or https address";
  }
  if (url.username || url.password) {
    return "it must not have a user name or a password";
  }
  if (url.pathname !== "/" || /[?#]/.test(text)) {
    return "it must not have anything after the port";
  }
  if (url.protocol === "http:") {
    return "over http only 127.0.0.1 with a port is allowed";
  }
  return "its name or port is not valid";
}
