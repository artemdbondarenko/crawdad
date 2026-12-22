import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Microphone, MicrophoneError } from "./microphone";
import { toPcm } from "./pcm";

vi.mock("./pcm", () => ({ toPcm: vi.fn(() => Promise.resolve(new ArrayBuffer(2))) }));

class FakeTrack extends EventTarget {
  readyState = "live";
  stop = vi.fn(() => {
    this.readyState = "ended";
  });
  unplug(): void {
    this.readyState = "ended";
    this.dispatchEvent(new Event("ended"));
  }
}

class FakeContext {
  static last: FakeContext | undefined;
  /** What `addModule` waits for. */
  static loading: Promise<void> = Promise.resolve();
  sampleRate = 48_000;
  state = "running";
  source = { connect: vi.fn() };
  audioWorklet = { addModule: vi.fn(() => FakeContext.loading) };
  createMediaStreamSource = vi.fn(() => this.source);
  close = vi.fn(() => {
    this.state = "closed";
    return Promise.resolve();
  });

  constructor() {
    FakeContext.last = this;
  }
}

class FakeNode {
  static last: FakeNode | undefined;
  port: { onmessage: ((event: { data: Float32Array }) => void) | null } = { onmessage: null };

  constructor(
    readonly context: FakeContext,
    readonly name: string,
  ) {
    FakeNode.last = this;
  }
}

const events = () => ({ recorded: vi.fn(), unplugged: vi.fn() });

describe("Microphone", () => {
  let track: FakeTrack;
  let getUserMedia: ReturnType<typeof vi.fn<(constraints: unknown) => Promise<unknown>>>;
  const signal = new AbortController().signal;

  beforeEach(() => {
    track = new FakeTrack();
    getUserMedia = vi.fn(() => Promise.resolve({ getTracks: () => [track] }));
    FakeContext.last = undefined;
    FakeContext.loading = Promise.resolve();
    FakeNode.last = undefined;
    vi.stubGlobal("navigator", { mediaDevices: { getUserMedia } });
    vi.stubGlobal("AudioContext", FakeContext);
    vi.stubGlobal("AudioWorkletNode", FakeNode);
    vi.mocked(toPcm).mockClear();
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  async function open(): Promise<Microphone> {
    const microphone = await Microphone.open(signal);
    if (!microphone) throw new Error("cancelled");
    return microphone;
  }

  function hear(...samples: number[]): void {
    FakeNode.last?.port.onmessage?.({ data: Float32Array.from(samples) });
  }

  it("VOICE-2: asks for the microphone alone, never for the camera", async () => {
    await open();

    expect(getUserMedia.mock.calls).toEqual([[{ audio: { channelCount: 1 } }]]);
    expect(track.stop).not.toHaveBeenCalled();
  });

  it("VOICE-7: keeps no sound before it is told to record", async () => {
    const microphone = await open();

    expect(FakeNode.last).toBeUndefined();
    expect(FakeContext.last?.createMediaStreamSource).not.toHaveBeenCalled();
    microphone.record(events());
    expect(FakeNode.last).toMatchObject({ name: "recorder" });
    expect(FakeContext.last?.source.connect).toHaveBeenCalledWith(FakeNode.last);
  });

  it("VOICE-8: counts the length by the recorded sound", async () => {
    const microphone = await open();
    const { recorded, unplugged } = events();
    microphone.record({ recorded, unplugged });

    hear(...new Array<number>(4_800).fill(0));
    hear(...new Array<number>(4_800).fill(0));

    expect(recorded.mock.calls).toEqual([[0.1], [0.2]]);
  });

  it("VOICE-3: turns the microphone off before it makes the sound for the service", async () => {
    const microphone = await open();
    microphone.record(events());
    hear(0.5);
    hear(0.25);

    const finished = microphone.finish();

    expect(track.stop).toHaveBeenCalled();
    expect(FakeContext.last?.close).toHaveBeenCalledTimes(1);
    expect(toPcm).toHaveBeenCalledWith([Float32Array.of(0.5), Float32Array.of(0.25)], 48_000);
    expect((await finished).byteLength).toBe(2);
  });

  it("VOICE-4: turns the microphone off and deletes the sound when it is discarded", async () => {
    const microphone = await open();
    microphone.record(events());
    hear(0.5);

    microphone.discard();
    microphone.discard();
    await microphone.finish();

    expect(track.stop).toHaveBeenCalled();
    expect(FakeNode.last?.port.onmessage).toBeNull();
    expect(FakeContext.last?.close).toHaveBeenCalledTimes(1);
    expect(toPcm).toHaveBeenCalledWith([], 48_000);
  });

  it("VOICE-8: says that the microphone was unplugged, and keeps what was recorded", async () => {
    const microphone = await open();
    const { recorded, unplugged } = events();
    microphone.record({ recorded, unplugged });
    hear(0.5);

    track.unplug();

    expect(unplugged).toHaveBeenCalledTimes(1);
    await microphone.finish();
    expect(toPcm).toHaveBeenCalledWith([Float32Array.of(0.5)], 48_000);
  });

  it("VOICE-8: notices a microphone that was unplugged before the recording began", async () => {
    const microphone = await open();
    const { recorded, unplugged } = events();
    track.unplug();

    microphone.record({ recorded, unplugged });

    expect(unplugged).toHaveBeenCalledTimes(1);
  });

  it("VOICE-4: turns off a microphone the browser gives after the owner cancelled", async () => {
    const cancel = new AbortController();
    let give: (stream: unknown) => void = () => undefined;
    getUserMedia.mockReturnValue(new Promise((resolve) => (give = resolve)));

    const opening = Microphone.open(cancel.signal);
    cancel.abort();
    give({ getTracks: () => [track] });

    expect(await opening).toBeUndefined();
    expect(track.stop).toHaveBeenCalled();
    expect(FakeContext.last?.audioWorklet.addModule).not.toHaveBeenCalled();
  });

  it("VOICE-4: turns the microphone off when the owner cancels while the recorder loads", async () => {
    const cancel = new AbortController();
    let loaded: () => void = () => undefined;
    FakeContext.loading = new Promise((resolve) => (loaded = resolve));

    const opening = Microphone.open(cancel.signal);
    await vi.waitFor(() => {
      expect(FakeContext.last?.audioWorklet.addModule).toHaveBeenCalled();
    });
    cancel.abort();
    loaded();

    expect(await opening).toBeUndefined();
    expect(track.stop).toHaveBeenCalled();
    expect(FakeContext.last?.close).toHaveBeenCalled();
  });

  it("VOICE-4: says nothing when the browser refuses after the owner cancelled", async () => {
    const cancel = new AbortController();
    cancel.abort();
    getUserMedia.mockRejectedValue(new DOMException("", "NotAllowedError"));

    expect(await Microphone.open(cancel.signal)).toBeUndefined();
  });

  it.each([
    ["NotFoundError", "missing"],
    ["NotAllowedError", "refused"],
    ["SecurityError", "refused"],
    ["NotReadableError", "unusable"],
  ])("VOICE-13: takes %s for %s", async (name, failure) => {
    getUserMedia.mockRejectedValue(new DOMException("", name));

    await expect(Microphone.open(signal)).rejects.toMatchObject({ failure });
  });

  it("VOICE-13: knows a page without access to microphones", async () => {
    vi.stubGlobal("navigator", {});

    await expect(Microphone.open(signal)).rejects.toThrow(new MicrophoneError("no_access"));
  });

  it("VOICE-13: turns the microphone off when it cannot be recorded", async () => {
    FakeContext.loading = Promise.reject(new DOMException("", "AbortError"));
    await expect(Microphone.open(signal)).rejects.toMatchObject({ failure: "unusable" });
    expect(track.stop).toHaveBeenCalledTimes(1);

    vi.stubGlobal("AudioContext", function () {
      throw new DOMException("", "NotSupportedError");
    });
    await expect(Microphone.open(signal)).rejects.toMatchObject({ failure: "unusable" });
    expect(track.stop).toHaveBeenCalledTimes(2);
  });
});
