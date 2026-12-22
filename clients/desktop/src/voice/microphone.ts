/// <reference types="vite/client" />
import recorderUrl from "./recorder.worklet.ts?worker&url";
import { Loudness } from "./level";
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

/** How long the microphone may give nothing at all before it counts as one that cannot be used (`VOICE-14`). */
export const DEAD_MS = 5000;
/** How long it may give complete silence, as a muted one does, before the recording begins anyway (`VOICE-14`). */
export const MUTE_MS = 3000;

/** The signal that the owner can speak: short and quiet, with soft ends. */
const SIGNAL = { hertz: 880, seconds: 0.12, volume: 0.1, fade: 0.03 };
/** Added to the signal before sound is kept, because the microphone hears it a little later. */
const ECHO_SECONDS = 0.06;
/** Headphones without a wire play late; more than this is not waited for. */
const MAX_LATENCY_SECONDS = 0.5;

/** What happens to a microphone that is on. */
export interface MicrophoneEvents {
  /** The first sound came after complete silence. */
  heard: () => void;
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
  /** Takes the sound as it comes; what nobody takes is gone. */
  private take: (piece: Float32Array) => void = () => undefined;
  /** Ends the waiting for the first sound, when the microphone goes off meanwhile. */
  private stopWaiting: () => void = () => undefined;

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

  /**
   * Waits until the microphone really gives sound and then plays the signal; keeps nothing of it (`VOICE-14`). The
   * signs that the microphone is on must be in sight by now (`VOICE-7`).
   *
   * @param level gets how loud it is, 0 to 1, from now until it is off (`VOICE-15`)
   * @returns whether it was heard; `false` too when it went off meanwhile
   * @throws MicrophoneError when it gives nothing at all or was unplugged
   */
  async wait(level: (level: number) => void): Promise<boolean> {
    // A browser may hold the sound of a page back until it is told to go on.
    if (this.context.state === "suspended") this.context.resume().catch(() => undefined);
    const heard = await this.firstSound(level);
    if (heard && this.context.state !== "closed") {
      const seconds = this.signal();
      await new Promise((resolve) => setTimeout(resolve, seconds * 1000));
    }
    return heard;
  }

  private firstSound(level: (level: number) => void): Promise<boolean> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const waiting = new Promise<boolean>((resolve, reject) => {
      timer = setTimeout(() => {
        reject(new MicrophoneError("unusable"));
      }, DEAD_MS);
      let any = false;
      this.take = (piece) => {
        if (isSound(piece)) {
          resolve(true);
        } else if (!any) {
          any = true;
          clearTimeout(timer);
          timer = setTimeout(() => {
            resolve(false);
          }, MUTE_MS);
        }
      };
      this.stopWaiting = () => {
        resolve(false);
      };
      this.connect(level);
      this.whenUnplugged(() => {
        reject(new MicrophoneError("missing"));
      });
    });
    return waiting.finally(() => {
      clearTimeout(timer);
      this.take = () => undefined;
    });
  }

  /** Plays the signal, if there is something to play it on; returns the seconds until it is over. */
  private signal(): number {
    const { context } = this;
    const { hertz, seconds, volume, fade } = SIGNAL;
    try {
      const tone = context.createOscillator();
      const gain = context.createGain();
      const start = context.currentTime;
      const end = start + seconds;
      tone.frequency.value = hertz;
      gain.gain.setValueAtTime(0, start);
      gain.gain.linearRampToValueAtTime(volume, start + fade);
      gain.gain.setValueAtTime(volume, end - fade);
      gain.gain.linearRampToValueAtTime(0, end);
      tone.connect(gain).connect(context.destination);
      tone.start(start);
      tone.stop(end);
    } catch {
      return 0;
    }
    // Not every browser knows it.
    const latency = (context.outputLatency as number | undefined) ?? 0;
    return seconds + ECHO_SECONDS + Math.min(latency, MAX_LATENCY_SECONDS);
  }

  /** Begins to keep the sound; call it after `wait`. */
  record({ heard, recorded, unplugged }: MicrophoneEvents): void {
    let samples = 0;
    let silent = true;
    this.take = (piece) => {
      this.pieces.push(piece);
      samples += piece.length;
      if (silent && isSound(piece)) {
        silent = false;
        heard();
      }
      recorded(samples / this.context.sampleRate);
    };
    this.whenUnplugged(unplugged);
  }

  private connect(level: (level: number) => void): void {
    const loudness = new Loudness(this.context.sampleRate, level);
    this.node = new AudioWorkletNode(this.context, "recorder", {
      numberOfOutputs: 0,
      channelCount: 1,
      channelCountMode: "explicit",
    });
    this.node.port.onmessage = ({ data }: MessageEvent<Float32Array>) => {
      this.take(data);
      loudness.add(data);
    };
    this.context.createMediaStreamSource(this.stream).connect(this.node);
  }

  private whenUnplugged(unplugged: () => void): void {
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
    this.stopWaiting();
    this.pieces = [];
    if (this.node) this.node.port.onmessage = null;
    if (this.context.state !== "closed") void this.context.close();
  }
}

/** A microphone that is muted or not yet awake gives nothing but zeros; a quiet room does not. */
function isSound(piece: Float32Array): boolean {
  return piece.some((sample) => sample !== 0);
}

function turnOff(stream: MediaStream): void {
  for (const track of stream.getTracks()) track.stop();
}
