/** An address of the service, or why a text is not one. */
export type ParsedAddress = { url: string } | { problem: AddressProblem };

export type AddressProblem = "http_not_local" | "invalid" | "more_after_port" | "not_web" | "user";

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
    return { problem: "invalid" };
  }
  return { problem: whatIsWrong(text) };
}

function whatIsWrong(text: string): AddressProblem {
  const url = URL.canParse(text) ? new URL(text) : undefined;
  if (!url || (url.protocol !== "http:" && url.protocol !== "https:")) {
    return "not_web";
  }
  if (url.username || url.password) {
    return "user";
  }
  if (url.pathname !== "/" || /[?#]/.test(text)) {
    return "more_after_port";
  }
  if (url.protocol === "http:") {
    return "http_not_local";
  }
  return "invalid";
}
