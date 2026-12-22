/** The part of a `fetch` response the pairing reads. */
export interface PairResponse {
  status: number;
  json(): Promise<unknown>;
}

/** Sends `POST /pair`; tests pass a fake one. */
export type PairFetch = (url: string, init: RequestInit) => Promise<PairResponse>;

/** Whether the service paired this device; on failure, the text to show the owner. */
export type PairingResult = { paired: true } | { paired: false; error: string };

const browserFetch: PairFetch = (url, init) => fetch(url, init);

/** Fills an array with cryptographically random values; tests pass a fake one. */
export type RandomSource = (array: Uint8Array<ArrayBuffer>) => Uint8Array<ArrayBuffer>;

const LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
/** The largest multiple of 26 a byte reaches: bytes from it up would favour the first letters. */
const FAIR_BYTES = 26 * Math.floor(256 / 26);

/**
 * A new check value (`SCREEN-6`): four capital letters `A`–`Z`, each alike, from a cryptographic random
 * source. The new device shows it, and the owner compares it with the request on a paired device.
 */
export function newCheck(random: RandomSource = (array) => crypto.getRandomValues(array)): string {
  let check = "";
  while (check.length < 4) {
    for (const byte of random(new Uint8Array(8))) {
      if (byte < FAIR_BYTES && check.length < 4) check += LETTERS[byte % 26];
    }
  }
  return check;
}

/**
 * Exchanges a pairing code for a device key: `POST /pair` to the service that served the page, with the
 * `check` value of this attempt. On 204 the service has set the key cookie; a device other than the
 * first gets its answer only when a paired device confirms or declines it, or the wait ends. 401 means
 * a wrong or expired code, any other answer a refusal.
 */
export async function pairDevice(
  code: string,
  check: string,
  fetchPair: PairFetch = browserFetch,
): Promise<PairingResult> {
  let response: PairResponse;
  try {
    response = await fetchPair("/pair", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ code, check }),
      credentials: "include",
      cache: "no-store",
    });
  } catch {
    return { paired: false, error: "Could not reach the service" };
  }
  if (response.status === 204) return { paired: true };
  if (response.status === 401) return { paired: false, error: "Invalid or expired code" };
  if (response.status === 403) {
    const error = await errorOf(response);
    if (error === "declined")
      return { paired: false, error: "Pairing was declined on a paired device" };
    if (error === "not_confirmed")
      return { paired: false, error: "Pairing was not confirmed in time" };
  }
  return { paired: false, error: "Pairing was refused by the service" };
}

/** The `error` of a JSON answer, if it has one. */
async function errorOf(response: PairResponse): Promise<string | undefined> {
  try {
    const body = await response.json();
    if (typeof body === "object" && body !== null && !Array.isArray(body) && "error" in body) {
      const error = (body as { error: unknown }).error;
      return typeof error === "string" ? error : undefined;
    }
  } catch {
    // Not JSON: a refusal all the same.
  }
  return undefined;
}

const PAIRING_LINK = "#pair=";

/**
 * The code of a pairing link `#pair=<code>`, read from `location.hash`; an empty string when the
 * link carries something other than six digits, `undefined` when the fragment is not a pairing link.
 */
export function pairingCodeFromHash(hash: string): string | undefined {
  if (!hash.startsWith(PAIRING_LINK)) return undefined;
  const code = hash.slice(PAIRING_LINK.length);
  return /^\d{6}$/.test(code) ? code : "";
}
