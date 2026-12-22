import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { DEAD_MS, Microphone, MicrophoneError, MUTE_MS } from "./microphone";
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
  currentTime = 2;
  outputLatency: number | undefined = undefined;
  destination = {};
  source = { connect: vi.fn() };
  resume = vi.fn(() => Promise.resolve());
  /** The volumes of the signal and when they are reached. */
  volume: Array<[value: number, at: number]> = [];
  tone = {
    frequency: { value: 0 },
    connect: vi.fn((gain: unknown) => gain),
    start: vi.fn(),
    stop: vi.fn(),
  };
  createOscillator = vi.fn(() => this.tone);
  createGain = vi.fn(() => {
    const reach = (value: number, at: number) => this.volume.push([value, at]);
    return { gain: { setValueAtTime: reach, linearRampToValueAtTime: reach }, connect: vi.fn() };
  });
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

const events = () => ({ heard: vi.fn(), recorded: vi.fn(), unplugged: vi.fn() });

describe("Microphone", () => {
  let track: FakeTrack;
  let getUserMedia: ReturnType<typeof vi.fn<(constraints: unknown) => Promise<unknown>>>;
  const signal = new AbortController().signal;
  const level = vi.fn();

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
    level.mockClear();
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  async function open(): Promise<Microphone> {
    const microphone = await Microphone.open(signal);
    if (!microphone) throw new Error("cancelled");
    return microphone;
  }

  /** Opens the microphone and lets it be heard, so that it can be recorded. */
  async function ready(): Promise<Microphone> {
    const microphone = await open();
    vi.useFakeTimers();
    const waiting = microphone.wait(level);
    hear(0.1);
    await vi.advanceTimersByTimeAsync(1000);
    expect(await waiting).toBe(true);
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

  it("VOICE-7, VOICE-14: keeps nothing of what comes before it is told to record", async () => {
    const microphone = await open();
    expect(FakeNode.last).toBeUndefined();

    vi.useFakeTimers();
    const waiting = microphone.wait(level);
    expect(FakeNode.last).toMatchObject({ name: "recorder" });
    expect(FakeContext.last?.source.connect).toHaveBeenCalledWith(FakeNode.last);
    hear(0, 0);
    hear(0.1);
    hear(0.2);
    await vi.advanceTimersByTimeAsync(1000);
    await waiting;
    hear(0.3);
    microphone.record(events());
    hear(0.4);
    await microphone.finish();

    expect(toPcm).toHaveBeenCalledWith([Float32Array.of(0.4)], 48_000);
  });

  it("VOICE-14: plays one soft signal at the first sound and waits until it is over", async () => {
    const microphone = await open();
    vi.useFakeTimers();
    const over = vi.fn();
    void microphone.wait(level).then(over);
    const context = FakeContext.last;
    if (!context) throw new Error("no context");

    await vi.advanceTimersByTimeAsync(1000);
    hear(0, 0);
    await vi.advanceTimersByTimeAsync(1000);
    expect(context.tone.start).not.toHaveBeenCalled();
    // Headphones that play a fifth of a second late.
    context.outputLatency = 0.2;
    hear(0, 0.01);
    hear(0.5);
    await vi.advanceTimersByTimeAsync(300);

    expect(context.tone.start.mock.calls).toEqual([[2]]);
    expect(context.tone.stop.mock.calls).toEqual([[2.12]]);
    expect(context.volume.map(([value]) => value)).toEqual([0, 0.1, 0.1, 0]);
    expect(over).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(100);
    expect(over).toHaveBeenCalledWith(true);
  });

  it("VOICE-15: tells how loud it is during the wait and the recording", async () => {
    const microphone = await ready();
    hear(...new Array<number>(4_800).fill(0));
    expect(level).toHaveBeenCalledTimes(1);
    microphone.record(events());
    hear(...new Array<number>(4_800).fill(0.5));

    expect(level).toHaveBeenLastCalledWith(1);
  });

  it("VOICE-14: complete silence for 3 seconds ends the wait without a signal", async () => {
    const microphone = await open();
    vi.useFakeTimers();
    const waiting = microphone.wait(level);
    hear(0, 0);
    await vi.advanceTimersByTimeAsync(MUTE_MS - 1);
    hear(0, 0);
    await vi.advanceTimersByTimeAsync(1);

    expect(await waiting).toBe(false);
    expect(FakeContext.last?.tone.start).not.toHaveBeenCalled();

    const { heard, recorded, unplugged } = events();
    microphone.record({ heard, recorded, unplugged });
    hear(0);
    expect(heard).not.toHaveBeenCalled();
    hear(0.1);
    hear(0.1);
    expect(heard).toHaveBeenCalledTimes(1);
  });

  it("VOICE-14: a microphone that gives nothing at all for 5 seconds cannot be used", async () => {
    const microphone = await open();
    vi.useFakeTimers();
    const failed = expect(microphone.wait(level)).rejects.toMatchObject({ failure: "unusable" });
    await vi.advanceTimersByTimeAsync(DEAD_MS);
    await failed;
  });

  it("VOICE-14: a signal that cannot be played does not keep the recording from beginning", async () => {
    const microphone = await open();
    FakeContext.last?.createOscillator.mockImplementation(() => {
      throw new DOMException("", "InvalidStateError");
    });
    const waiting = microphone.wait(level);
    hear(0.1);

    expect(await waiting).toBe(true);
  });

  it("VOICE-14: tells a context the browser holds back to go on", async () => {
    const microphone = await open();
    if (FakeContext.last) FakeContext.last.state = "suspended";
    const waiting = microphone.wait(level);
    expect(FakeContext.last?.resume).toHaveBeenCalledTimes(1);
    microphone.discard();
    await waiting;
  });

  it("VOICE-14, VOICE-4: ends the wait when it is turned off, without a signal", async () => {
    const microphone = await open();
    const waiting = microphone.wait(level);
    microphone.discard();

    expect(await waiting).toBe(false);
    expect(track.stop).toHaveBeenCalled();
    expect(FakeContext.last?.tone.start).not.toHaveBeenCalled();
  });

  it("VOICE-14, VOICE-13: a microphone unplugged during the wait is missing", async () => {
    const microphone = await open();
    const waiting = microphone.wait(level);
    track.unplug();

    await expect(waiting).rejects.toMatchObject({ failure: "missing" });
  });

  it("VOICE-8: counts the length by the recorded sound", async () => {
    const microphone = await ready();
    const { heard, recorded, unplugged } = events();
    microphone.record({ heard, recorded, unplugged });

    hear(...new Array<number>(4_800).fill(0));
    hear(...new Array<number>(4_800).fill(0));

    expect(recorded.mock.calls).toEqual([[0.1], [0.2]]);
  });

  it("VOICE-3: turns the microphone off before it makes the sound for the service", async () => {
    const microphone = await ready();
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
    const microphone = await ready();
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
    const microphone = await ready();
    const { heard, recorded, unplugged } = events();
    microphone.record({ heard, recorded, unplugged });
    hear(0.5);

    track.unplug();

    expect(unplugged).toHaveBeenCalledTimes(1);
    await microphone.finish();
    expect(toPcm).toHaveBeenCalledWith([Float32Array.of(0.5)], 48_000);
  });

  it("VOICE-8: notices a microphone that was unplugged before the recording began", async () => {
    const microphone = await ready();
    const { heard, recorded, unplugged } = events();
    track.unplug();

    microphone.record({ heard, recorded, unplugged });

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
