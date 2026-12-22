import { describe, expect, it } from "vitest";
import {
  askForSpeech,
  cancelSpeech,
  newRecordingId,
  recognizeSpeech,
  type SpeechResponse,
} from "./speech";

/** Plays `/speech`: records the requests and gives one answer, or a network failure. */
function fakeSpeech(status: number | "offline", body: unknown = undefined) {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const fetch = (url: string, init: RequestInit): Promise<SpeechResponse> => {
    calls.push({ url, init });
    if (status === "offline") return Promise.reject(new TypeError("Failed to fetch"));
    const json = () =>
      body === undefined ? Promise.reject(new SyntaxError("no JSON")) : Promise.resolve(body);
    return Promise.resolve({ status, json });
  };
  return { calls, fetch };
}

const FAILURES = [
  [400, "invalid"],
  [401, "not_paired"],
  [403, "forbidden"],
  [404, "failed"],
  [405, "failed"],
  [409, "cancelled"],
  [411, "invalid"],
  [413, "invalid"],
  [429, "busy"],
  [500, "failed"],
  [503, "not_installed"],
  ["offline", "offline"],
] as const;

describe("newRecordingId", () => {
  it("SPEECH-3: makes 32 random hexadecimal characters", () => {
    const ids = Array.from({ length: 50 }, newRecordingId);

    for (const id of ids) expect(id).toMatch(/^[0-9a-f]{32}$/);
    expect(new Set(ids).size).toBe(50);
  });
});

describe("askForSpeech", () => {
  it("SPEECH-1: asks with POST and takes 204 for yes", async () => {
    const service = fakeSpeech(204);

    expect(await askForSpeech(service.fetch)).toBeUndefined();

    expect(service.calls).toEqual([
      { url: "/speech", init: { method: "POST", credentials: "include", cache: "no-store" } },
    ]);
  });

  it.each(FAILURES)("SPEECH-5, VOICE-13: takes %s for %s", async (status, failure) => {
    expect(await askForSpeech(fakeSpeech(status).fetch)).toBe(failure);
  });

  it("SPEECH-1: takes no other success for yes", async () => {
    expect(await askForSpeech(fakeSpeech(200).fetch)).toBe("failed");
  });
});

describe("recognizeSpeech", () => {
  const sound = new ArrayBuffer(4);

  it("SPEECH-1, SPEECH-3: puts the sound under its id and gives the text", async () => {
    const service = fakeSpeech(200, { text: "Run the tests." });

    expect(await recognizeSpeech("0a", sound, service.fetch)).toEqual({ text: "Run the tests." });

    expect(service.calls).toEqual([
      {
        url: "/speech/0a",
        init: {
          method: "PUT",
          headers: { "Content-Type": "application/octet-stream" },
          body: sound,
          credentials: "include",
          cache: "no-store",
        },
      },
    ]);
    expect(service.calls[0]?.init.body).toBe(sound);
  });

  it("SPEECH-5: gives an empty text when no speech was heard", async () => {
    expect(await recognizeSpeech("0a", sound, fakeSpeech(200, { text: "" }).fetch)).toEqual({
      text: "",
    });
  });

  it.each(FAILURES)("SPEECH-5, VOICE-13: takes %s for %s", async (status, failure) => {
    expect(await recognizeSpeech("0a", sound, fakeSpeech(status).fetch)).toEqual({ failure });
  });

  it.each([[undefined], [null], [{}], [{ text: 1 }], ["text"]])(
    "SPEECH-5: takes 200 with %j for a failure",
    async (body) => {
      expect(await recognizeSpeech("0a", sound, fakeSpeech(200, body).fetch)).toEqual({
        failure: "failed",
      });
    },
  );
});

describe("cancelSpeech", () => {
  it("SPEECH-1, VOICE-4: deletes the recording, also while the page closes", () => {
    const service = fakeSpeech(204);

    cancelSpeech("0a", service.fetch);

    expect(service.calls).toEqual([
      {
        url: "/speech/0a",
        init: { method: "DELETE", keepalive: true, credentials: "include", cache: "no-store" },
      },
    ]);
  });

  it("VOICE-4: passes over a failure", async () => {
    cancelSpeech("0a", fakeSpeech("offline").fetch);

    // An unhandled rejection would fail the run.
    await new Promise((resolve) => setTimeout(resolve));
  });
});
