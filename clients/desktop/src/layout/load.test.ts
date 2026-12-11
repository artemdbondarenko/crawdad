import { describe, expect, it } from "vitest";
import { BUILTIN_LAYOUT } from "./builtin";
import type { Layout } from "./format";
import { LAYOUT_URL, loadLayout, type LayoutResponse } from "./load";

const OWN: Layout = {
  format: 1,
  variants: [{ root: { region: "app", slots: [{ slot: "head", widgets: ["title", "status"] }] } }],
};

/** Plays the service: records every request and answers as the test says. */
function service(answer: () => Promise<LayoutResponse>) {
  const requests: Array<[string, RequestInit]> = [];
  const fetch = (url: string, init: RequestInit): Promise<LayoutResponse> => {
    requests.push([url, init]);
    return answer();
  };
  return { requests, fetch };
}

const answering = (ok: boolean, body: () => unknown) => () =>
  Promise.resolve({ ok, json: () => Promise.resolve().then(body) });

describe("loadLayout", () => {
  it("PAGE-6: takes a valid layout from GET /ui/layout.json, asking exactly once", async () => {
    const { requests, fetch } = service(answering(true, () => OWN));
    expect(await loadLayout(fetch)).toEqual(OWN);
    expect(requests).toHaveLength(1);
    expect(requests[0]?.[0]).toBe(LAYOUT_URL);
    expect(LAYOUT_URL).toBe("/ui/layout.json");
    expect(requests[0]?.[1].method).toBe("GET");
  });

  it("PAGE-6: uses the built-in layout when the service answers 404", async () => {
    const { requests, fetch } = service(answering(false, () => OWN));
    expect(await loadLayout(fetch)).toBe(BUILTIN_LAYOUT);
    expect(requests).toHaveLength(1);
  });

  it("PAGE-6: uses the built-in layout when the service cannot be reached", async () => {
    const { requests, fetch } = service(() => Promise.reject(new TypeError("Failed to fetch")));
    expect(await loadLayout(fetch)).toBe(BUILTIN_LAYOUT);
    expect(requests).toHaveLength(1);
  });

  it("PAGE-6: uses the built-in layout when the answer is not JSON", async () => {
    const { requests, fetch } = service(
      answering(true, () => {
        throw new SyntaxError("Unexpected token <");
      }),
    );
    expect(await loadLayout(fetch)).toBe(BUILTIN_LAYOUT);
    expect(requests).toHaveLength(1);
  });

  it("PAGE-6, LAYOUT-3: uses the built-in layout when the layout is refused, telling the service nothing", async () => {
    const { requests, fetch } = service(
      answering(true, () => ({ ...OWN, variants: [{ root: { region: "App", slots: [] } }] })),
    );
    expect(await loadLayout(fetch)).toBe(BUILTIN_LAYOUT);
    expect(requests).toHaveLength(1);
  });
});
