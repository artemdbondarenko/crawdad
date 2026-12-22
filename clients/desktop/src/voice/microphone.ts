/// <reference types="vite/client" />
import recorderUrl from "./recorder.worklet.ts?worker&url";
import { toPcm } from "./pcm";

/**
 * Why the microphone is not on (`VOICE-13`): there is none; the browser or the app does not allow it; the page
 * has no access to microphones at this address; it cannot be used, for example while another program has it.
 */
export type MicrophoneFailure = "missing" | "refused" | "no_access" | "unusable";

export class MicrophoneError extends Error {
  readonly failure: MicrophoneFailure;

  constructor(failure: MicrophoneFailure) {
    super(`The microphone is not on: ${failure}`);
    this.failure = failure;
  }
}

const FAILURES: Record<string, MicrophoneFailure> = {
  NotFoundError: "missing",
  NotAllowedError: "refused",
  SecurityError: "refused",
};

/** What happens to a microphone that is on. */
export interface MicrophoneEvents {
  /** Sound was recorded; `seconds` is the length of all of it, counted by the sound and not by a clock. */
  recorded: (seconds: number) => void;
  /** The microphone was unplugged; what was recorded before is kept. */
  unplugged: () => void;
}

/** A microphone that is on. It keeps no sound until `record`, and is off after `finish` or `discard`. */
export class Microphone {
  private readonly stream: MediaStream;
  private readonly context: AudioContext;
  private node: AudioWorkletNode | undefined;
  private pieces: Float32Array[] = [];

  private constructor(stream: MediaStream, context: AudioContext) {
    this.stream = stream;
    this.context = context;
  }

  /**
   * Asks the browser for the microphone alone and turns it on; call it only after a press of the owner
   * (`VOICE-2`). When `signal` is aborted meanwhile, a microphone the browser still gives goes off at once.
   *
   * @returns the microphone, or `undefined` when `signal` was aborted
   * @throws MicrophoneError when there is no microphone to use
   */
  static async open(signal: AbortSignal): Promise<Microphone | undefined> {
    // The types do not know that a browser leaves this out for a page it does not hold for secure.
    const devices = navigator.mediaDevices as MediaDevices | undefined;
    if (!devices) throw new MicrophoneError("no_access");
    let microphone: Microphone | undefined;
    try {
      const stream = await devices.getUserMedia({ audio: { channelCount: 1 } });
      try {
        // At the rate of the device: the sound is brought to the rate of the service at the end.
        microphone = new Microphone(stream, new AudioContext());
      } catch (error) {
        turnOff(stream);
        throw error;
      }
      if (!signal.aborted) await microphone.context.audioWorklet.addModule(recorderUrl);
    } catch (error) {
      microphone?.discard();
      if (signal.aborted) return undefined;
      const name = error instanceof Error || error instanceof DOMException ? error.name : "";
      throw new MicrophoneError(FAILURES[name] ?? "unusable");
    }
    if (signal.aborted) {
      microphone.discard();
      return undefined;
    }
    return microphone;
  }

  /** Begins to keep the sound; the signs that the microphone is on must be in sight by now (`VOICE-7`). */
  record({ recorded, unplugged }: MicrophoneEvents): void {
    let samples = 0;
    this.node = new AudioWorkletNode(this.context, "recorder", {
      numberOfOutputs: 0,
      channelCount: 1,
      channelCountMode: "explicit",
    });
    this.node.port.onmessage = ({ data }: MessageEvent<Float32Array>) => {
      this.pieces.push(data);
      samples += data.length;
      recorded(samples / this.context.sampleRate);
    };
    this.context.createMediaStreamSource(this.stream).connect(this.node);
    for (const track of this.stream.getTracks()) {
      // Does not come when the page itself turns the microphone off.
      track.addEventListener("ended", unplugged);
      if (track.readyState === "ended") unplugged();
    }
  }

  /** Turns the microphone off at once and gives what was recorded, as the service takes it (`SPEECH-3`). */
  finish(): Promise<ArrayBuffer> {
    const { pieces } = this;
    const { sampleRate } = this.context;
    this.discard();
    return toPcm(pieces, sampleRate);
  }

  /** Turns the microphone off and deletes the sound; does nothing when it is off. */
  discard(): void {
    turnOff(this.stream);
    this.pieces = [];
    if (this.node) this.node.port.onmessage = null;
    if (this.context.state !== "closed") void this.context.close();
  }
}

function turnOff(stream: MediaStream): void {
  for (const track of stream.getTracks()) track.stop();
}
