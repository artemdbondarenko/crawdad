import { BUILTIN_LAYOUT } from "./builtin";
import { checkLayout, type Layout } from "./format";

/** The part of a `fetch` response the loader reads. */
export interface LayoutResponse {
  readonly ok: boolean;
  json(): Promise<unknown>;
}

export type LayoutFetch = (url: string, init: RequestInit) => Promise<LayoutResponse>;

/** Where the page takes its layout from (`PAGE-6`). */
export const LAYOUT_URL = "/ui/layout.json";

const browserFetch: LayoutFetch = (url, init) => fetch(url, init);

/**
 * Takes the layout from `GET /ui/layout.json` before the page is put together (`PAGE-6`). When the
 * request fails, the answer is not a success, the body is not JSON or the layout does not pass
 * `LAYOUT-2` and `LAYOUT-3`, it returns the built-in layout and tells the service nothing.
 */
export async function loadLayout(fetchLayout: LayoutFetch = browserFetch): Promise<Layout> {
  try {
    const response = await fetchLayout(LAYOUT_URL, { method: "GET", cache: "no-store" });
    if (!response.ok) return BUILTIN_LAYOUT;
    return checkLayout(await response.json()).layout ?? BUILTIN_LAYOUT;
  } catch {
    return BUILTIN_LAYOUT;
  }
}
