/** The most pictures of one message (`PIC-18`). */
export const MAX_PICTURES = 10;

/** A picture of a message that is not sent yet: the very bytes that will be sent, and its size in pixels. */
export interface MessagePicture {
  readonly blob: Blob;
  readonly width: number;
  readonly height: number;
  /** The client made it smaller (`PIC-5`). */
  readonly reduced: boolean;
}

/** Why the service did not take a picture: the answers of `PIC-11`, and `offline` when none came. */
export type PictureFailure =
  "offline" | "forbidden" | "not_paired" | "invalid" | "too_large" | "busy" | "full" | "failed";

const FAILURES: Record<number, PictureFailure> = {
  400: "invalid",
  401: "not_paired",
  403: "forbidden",
  411: "invalid",
  413: "too_large",
  429: "busy",
  507: "full",
};

/** Sends one picture (`PIC-9`); `undefined` once the service has it. */
export async function sendPicture(
  id: string,
  blob: Blob,
  send: (url: string, init: RequestInit) => Promise<{ status: number }>,
  signal: AbortSignal,
): Promise<PictureFailure | undefined> {
  try {
    const { status } = await send(`/pictures/${id}`, {
      method: "PUT",
      credentials: "include",
      cache: "no-store",
      headers: { "Content-Type": "application/octet-stream" },
      body: blob,
      signal,
    });
    return status === 204 ? undefined : (FAILURES[status] ?? "failed");
  } catch {
    return "offline";
  }
}
