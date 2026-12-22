import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { encode, toPcm } from "./pcm";

/** The part of an audio context for files that `toPcm` uses; its "rendering" repeats the first sample. */
class FakeOfflineContext {
  static last: FakeOfflineContext | undefined;
  recorded = new Float32Array();
  recordedRate = 0;
  readonly destination = {};

  constructor(
    readonly channels: number,
    readonly length: number,
    readonly rate: number,
  ) {
    FakeOfflineContext.last = this;
  }

  createBuffer(_channels: number, length: number, rate: number) {
    this.recorded = new Float32Array(length);
    this.recordedRate = rate;
    return { getChannelData: () => this.recorded };
  }

  createBufferSource() {
    return { buffer: null, connect: vi.fn(), start: vi.fn() };
  }

  startRendering() {
    const rendered = new Float32Array(this.length).fill(this.recorded[0] ?? 0);
    return Promise.resolve({ getChannelData: () => rendered });
  }
}

describe("encode", () => {
  it("SPEECH-3: writes 16-bit signed little-endian numbers and cuts off what is too loud", () => {
    const bytes = new Uint8Array(encode(Float32Array.of(0, 1, -1, 2, -2)));

    expect([...bytes]).toEqual([0, 0, 0xff, 0x7f, 0x01, 0x80, 0xff, 0x7f, 0x01, 0x80]);
  });
});

describe("toPcm", () => {
  beforeEach(() => {
    FakeOfflineContext.last = undefined;
    vi.stubGlobal("OfflineAudioContext", FakeOfflineContext);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("SPEECH-3: brings all pieces in their order to 16000 samples a second, one channel", async () => {
    const sound = await toPcm([Float32Array.of(0.5, 0.25), Float32Array.of(0.125)], 48_000);

    const context = FakeOfflineContext.last;
    expect(context).toMatchObject({ channels: 1, length: 1, rate: 16_000, recordedRate: 48_000 });
    expect([...(context?.recorded ?? [])]).toEqual([0.5, 0.25, 0.125]);
    expect(sound.byteLength).toBe(2);
  });

  it.each([
    [44_100, 44_100, 32_000],
    // One sample more than a second: half a sample is not lost, and the length stays even.
    [44_100, 44_101, 32_002],
    [16_000, 7, 14],
  ])("SPEECH-3: at %i Hz makes of %i samples %i bytes", async (rate, length, bytes) => {
    expect((await toPcm([new Float32Array(length)], rate)).byteLength).toBe(bytes);
  });

  it("VOICE-8, SPEECH-3: gives at most 5 minutes", async () => {
    const pieces = [new Float32Array(8_000 * 300), new Float32Array(128)];

    expect((await toPcm(pieces, 8_000)).byteLength).toBe(9_600_000);
  });

  it("SPEECH-3: gives nothing when nothing was recorded", async () => {
    expect((await toPcm([], 48_000)).byteLength).toBe(0);
    expect(FakeOfflineContext.last).toBeUndefined();
  });
});
