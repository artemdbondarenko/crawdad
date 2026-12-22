import { afterEach, expect, it, vi } from "vitest";

afterEach(() => {
  vi.unstubAllGlobals();
});

it("VOICE-2: hands on a copy of the sound, and nothing while there is none", async () => {
  const port = { postMessage: vi.fn() };
  const register = vi.fn();
  vi.stubGlobal(
    "AudioWorkletProcessor",
    class {
      port = port;
    },
  );
  vi.stubGlobal("registerProcessor", register);
  await import("./recorder.worklet");
  const [name, Recorder] = register.mock.calls[0] as [
    string,
    new () => { process: (inputs: Float32Array[][]) => boolean },
  ];
  const recorder = new Recorder();
  const sound = Float32Array.of(0.5, -0.5);

  expect(name).toBe("recorder");
  expect(recorder.process([[]])).toBe(true);
  expect(recorder.process([[sound]])).toBe(true);
  sound.fill(0);

  expect(port.postMessage.mock.calls).toEqual([[Float32Array.of(0.5, -0.5)]]);
});
