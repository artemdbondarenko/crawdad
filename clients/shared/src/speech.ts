/** Why there is no text: the answers of `SPEECH-5`, and `offline` when none came. */
export type SpeechFailure =
  | "offline"
  | "forbidden"
  | "not_paired"
  | "not_installed"
  | "busy"
  | "invalid"
  | "cancelled"
  | "failed";

/** The text of a recording, empty when no speech was heard, or why there is none. */
export type SpeechResult = { text: string } | { failure: SpeechFailure };

/** The part of a `fetch` response the speech requests read. */
export interface SpeechResponse {
  status: number;
  json: () => Promise<unknown>;
}

/** Sends the requests to `/speech`; tests pass a fake one. */
export type SpeechFetch = (url: string, init: RequestInit) => Promise<SpeechResponse>;

const FAILURES: Record<number, SpeechFailure> = {
  400: "invalid",
  401: "not_paired",
  403: "forbidden",
  409: "cancelled",
  411: "invalid",
  413: "invalid",
  429: "busy",
  503: "not_installed",
};

const SAME_SERVICE: RequestInit = { credentials: "include", cache: "no-store" };

const browserFetch: SpeechFetch = (url, init) => fetch(url, init);

/** The id of a new recording: 32 random characters of `0-9a-f` (`SPEECH-3`). */
export function newRecordingId(): string {
  // Not `randomUUID`, which a browser gives only to pages it holds for secure.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}

/** Asks whether a recording can be recognized now (`POST /speech`); `undefined` means yes. */
export async function askForSpeech(
  fetchSpeech: SpeechFetch = browserFetch,
): Promise<SpeechFailure | undefined> {
  try {
    const { status } = await fetchSpeech("/speech", { ...SAME_SERVICE, method: "POST" });
    return status === 204 ? undefined : failureOf(status);
  } catch {
    return "offline";
  }
}

/** Sends the sound of a recording (`SPEECH-3`) and waits for its text. */
export async function recognizeSpeech(
  id: string,
  sound: ArrayBuffer,
  fetchSpeech: SpeechFetch = browserFetch,
): Promise<SpeechResult> {
  let response: SpeechResponse;
  try {
    response = await fetchSpeech(`/speech/${id}`, {
      ...SAME_SERVICE,
      method: "PUT",
      headers: { "Content-Type": "application/octet-stream" },
      body: sound,
    });
  } catch {
    return { failure: "offline" };
  }
  if (response.status !== 200) return { failure: failureOf(response.status) };
  try {
    const answer = (await response.json()) as { text?: unknown } | null;
    return typeof answer?.text === "string" ? { text: answer.text } : { failure: "failed" };
  } catch {
    return { failure: "failed" };
  }
}

/** Cancels a recording that was sent. Nobody waits for the answer, and it goes out also while the page closes. */
export function cancelSpeech(id: string, fetchSpeech: SpeechFetch = browserFetch): void {
  void fetchSpeech(`/speech/${id}`, { ...SAME_SERVICE, method: "DELETE", keepalive: true }).catch(
    () => undefined,
  );
}

function failureOf(status: number): SpeechFailure {
  return FAILURES[status] ?? "failed";
}
