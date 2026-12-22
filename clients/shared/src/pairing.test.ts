import { describe, expect, it } from "vitest";
import { newCheck, pairDevice, pairingCodeFromHash, type PairResponse } from "./pairing";

/**
 * Plays `POST /pair`: records the request and gives one answer, a status with an optional JSON body, a
 * body that is not JSON, or a network failure.
 */
function fakePair(answer: number | "offline", body?: unknown) {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const fetch = (url: string, init: RequestInit): Promise<PairResponse> => {
    calls.push({ url, init });
    return answer === "offline"
      ? Promise.reject(new TypeError("Failed to fetch"))
      : Promise.resolve({
          status: answer,
          json: () =>
            body === undefined ? Promise.reject(new SyntaxError("no JSON")) : Promise.resolve(body),
        });
  };
  return { calls, fetch };
}

describe("pairDevice", () => {
  it("PAIR-6, PAIR-8: posts the code and the check value as JSON to the same origin, with cookies and without the cache", async () => {
    const service = fakePair(204);

    await pairDevice("123456", "KXRT", service.fetch);

    expect(service.calls).toEqual([
      {
        url: "/pair",
        init: {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ code: "123456", check: "KXRT" }),
          credentials: "include",
          cache: "no-store",
        },
      },
    ]);
  });

  it("SCREEN-4: succeeds on 204", async () => {
    expect(await pairDevice("123456", "KXRT", fakePair(204).fetch)).toEqual({ paired: true });
  });

  it("SCREEN-4: says the code is invalid or expired on 401", async () => {
    expect(await pairDevice("000000", "KXRT", fakePair(401).fetch)).toEqual({
      paired: false,
      error: "Invalid or expired code",
    });
  });

  it("SCREEN-8: says a paired device declined it", async () => {
    expect(await pairDevice("123456", "KXRT", fakePair(403, { error: "declined" }).fetch)).toEqual({
      paired: false,
      error: "Pairing was declined on a paired device",
    });
  });

  it("SCREEN-8: says it was not confirmed in time", async () => {
    expect(
      await pairDevice("123456", "KXRT", fakePair(403, { error: "not_confirmed" }).fetch),
    ).toEqual({ paired: false, error: "Pairing was not confirmed in time" });
  });

  it.each([
    ["a foreign page", { error: "forbidden" }],
    ["another error", { error: "declined_later" }],
    ["no error", {}],
    ["not an object", ["declined"]],
  ])("SCREEN-5: says the service refused on 403 with %s", async (_name, body) => {
    expect(await pairDevice("123456", "KXRT", fakePair(403, body).fetch)).toEqual({
      paired: false,
      error: "Pairing was refused by the service",
    });
  });

  it.each([403, 400, 500, 200])("SCREEN-5: says the service refused on %i", async (status) => {
    expect(await pairDevice("123456", "KXRT", fakePair(status).fetch)).toEqual({
      paired: false,
      error: "Pairing was refused by the service",
    });
  });

  it("SCREEN-5: says the service cannot be reached when the request fails", async () => {
    expect(await pairDevice("123456", "KXRT", fakePair("offline").fetch)).toEqual({
      paired: false,
      error: "Could not reach the service",
    });
  });
});

describe("newCheck", () => {
  it("SCREEN-6: is four capital letters, new each time", () => {
    const first = newCheck();
    const second = newCheck();

    expect(first).toMatch(/^[A-Z]{4}$/);
    expect(second).toMatch(/^[A-Z]{4}$/);
    // One chance in 456 976 to fail by luck.
    expect(second).not.toBe(first);
  });

  it("SCREEN-6: takes every letter alike, skipping the random bytes that would favour some", () => {
    const bytes = [0, 234, 25, 255, 26, 233];
    const source = (array: Uint8Array<ArrayBuffer>): Uint8Array<ArrayBuffer> => {
      for (let i = 0; i < array.length; i++) array[i] = bytes.shift() ?? 0;
      return array;
    };

    // 0 → A, 25 → Z, 26 → A, 233 → Z; 234 and 255 are dropped.
    expect(newCheck(source)).toBe("AZAZ");
  });
});

describe("pairingCodeFromHash", () => {
  it("SCREEN-2: reads a six-digit code from a pairing link", () => {
    expect(pairingCodeFromHash("#pair=123456")).toBe("123456");
  });

  it("SCREEN-2: gives an empty code for a pairing link whose code is not six digits", () => {
    expect(pairingCodeFromHash("#pair=")).toBe("");
    expect(pairingCodeFromHash("#pair=12345")).toBe("");
    expect(pairingCodeFromHash("#pair=1234567")).toBe("");
    expect(pairingCodeFromHash("#pair=<b>x</b>")).toBe("");
  });

  it("SCREEN-2: gives nothing when the fragment is not a pairing link", () => {
    expect(pairingCodeFromHash("")).toBeUndefined();
    expect(pairingCodeFromHash("#")).toBeUndefined();
    expect(pairingCodeFromHash("#section")).toBeUndefined();
    expect(pairingCodeFromHash("#x&pair=123456")).toBeUndefined();
  });
});
