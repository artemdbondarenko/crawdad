import {
  askForSpeech,
  cancelSpeech,
  newRecordingId,
  recognizeSpeech,
  type SpeechFailure,
  type SpeechFetch,
} from "@crawdad/shared";
import type { ChatConnection } from "../widgets/widget";
import { Microphone, MicrophoneError, type MicrophoneFailure } from "./microphone";
import { MAX_SECONDS } from "./pcm";

/** How long before the longest recording the owner is warned (`VOICE-8`), in seconds. */
export const WARNING_SECONDS = 30;

/**
 * How a dictation ended: with a text; with the recording deleted, but not by the owner (`VOICE-9`); without a text
 * (`VOICE-13`), where `silence` means that no speech was heard.
 */
export type DictationEnd =
  | { readonly kind: "text"; readonly text: string }
  | { readonly kind: "deleted" }
  | { readonly kind: "failure"; readonly failure: MicrophoneFailure | SpeechFailure | "silence" };

/** What the page shows of a dictation. */
export type DictationState =
  /** `end` is how the last one ended; absent before the first one and after the owner cancelled it. */
  | { readonly phase: "off"; readonly end?: DictationEnd }
  | { readonly phase: "starting" }
  /** The microphone is on; `seconds` counts the recorded sound, `ending` says that little is left. */
  | { readonly phase: "recording"; readonly seconds: number; readonly ending: boolean }
  | { readonly phase: "recognizing" };

/** What a dictation needs; by default the browser's own. */
export interface DictationDependencies {
  readonly fetch?: SpeechFetch;
  readonly open?: (signal: AbortSignal) => Promise<Microphone | undefined>;
}

/** One dictation, from the press of the button to its end. */
interface Run {
  readonly abort: AbortController;
  microphone?: Microphone;
  /** The id of the recording, once it was sent. */
  sent?: string;
}

/**
 * The one dictation of the page: whether the microphone is on, and everything that turns it off. It belongs to the
 * chat that is shown, because going to another one cancels it (`VOICE-9`).
 */
export class Dictation {
  private current: DictationState = { phase: "off" };
  private run: Run | undefined;
  private visit: number;
  private readonly listeners = new Set<(state: DictationState) => void>();
  private readonly fetch: SpeechFetch | undefined;
  private readonly open: (signal: AbortSignal) => Promise<Microphone | undefined>;

  constructor(connection: ChatConnection, dependencies: DictationDependencies = {}) {
    this.fetch = dependencies.fetch;
    this.open = dependencies.open ?? ((signal) => Microphone.open(signal));
    this.visit = connection.conversation.visit;
    connection.subscribe(({ state, visit }) => {
      const left = visit !== this.visit;
      this.visit = visit;
      if (left || state !== "connected") this.drop();
    });
  }

  get state(): DictationState {
    return this.current;
  }

  /** Calls `listener` on every change; returns the function that stops it. */
  subscribe(listener: (state: DictationState) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Turns the microphone on; call it only for a press of its button (`VOICE-2`). */
  async start(): Promise<void> {
    if (this.run) return;
    const run: Run = { abort: new AbortController() };
    this.run = run;
    this.show({ phase: "starting" });

    const failure = await askForSpeech(this.fetch);
    if (this.run !== run) return;
    if (failure) {
      this.end({ kind: "failure", failure });
      return;
    }
    let microphone: Microphone | undefined;
    try {
      microphone = await this.open(run.abort.signal);
    } catch (error) {
      if (this.run !== run) return;
      const failure = error instanceof MicrophoneError ? error.failure : "unusable";
      this.end({ kind: "failure", failure });
      return;
    }
    if (!microphone) return;
    if (this.run !== run) {
      microphone.discard();
      return;
    }
    run.microphone = microphone;
    // The signs are there before the first sound is kept (VOICE-7).
    this.show({ phase: "recording", seconds: 0, ending: false });
    try {
      microphone.record({
        recorded: (seconds) => this.recorded(run, seconds),
        unplugged: () => void this.finish(run),
      });
    } catch {
      microphone.discard();
      this.end({ kind: "failure", failure: "unusable" });
    }
  }

  /** Ends the recording and has it recognized (`VOICE-3`); does nothing while there is none. */
  async finish(run = this.run): Promise<void> {
    if (!run?.microphone || this.run !== run || this.current.phase !== "recording") return;
    // Off before the signs go away (VOICE-7).
    const sound = run.microphone.finish();
    this.show({ phase: "recognizing" });
    let pcm: ArrayBuffer;
    try {
      pcm = await sound;
    } catch {
      if (this.run === run) this.end({ kind: "failure", failure: "failed" });
      return;
    }
    if (this.run !== run) return;
    if (pcm.byteLength === 0) {
      this.end({ kind: "failure", failure: "silence" });
      return;
    }
    run.sent = newRecordingId();
    const result = await recognizeSpeech(run.sent, pcm, this.fetch);
    // An answer that comes after the dictation was cancelled is nobody's (VOICE-4).
    if (this.run !== run) return;
    if ("text" in result) {
      const { text } = result;
      this.end(text === "" ? { kind: "failure", failure: "silence" } : { kind: "text", text });
    } else if (result.failure === "cancelled") {
      this.end({ kind: "deleted" });
    } else {
      this.end({ kind: "failure", failure: result.failure });
    }
  }

  /** The owner cancels (`VOICE-4`): the microphone goes off, the sound is deleted, and no text comes. */
  cancel(): void {
    if (!this.run) return;
    this.release(this.run);
    this.end();
  }

  /** Cancels because the page can no longer use what it hears (`VOICE-9`), and says so if there was a recording. */
  drop(): void {
    if (!this.run) return;
    const { phase } = this.current;
    this.release(this.run);
    this.end(phase === "starting" ? undefined : { kind: "deleted" });
  }

  private recorded(run: Run, seconds: number): void {
    if (this.run !== run || this.current.phase !== "recording") return;
    if (seconds >= MAX_SECONDS) {
      void this.finish(run);
      return;
    }
    const whole = Math.floor(seconds);
    if (whole === this.current.seconds) return;
    const ending = seconds >= MAX_SECONDS - WARNING_SECONDS;
    this.show({ phase: "recording", seconds: whole, ending });
  }

  private release({ abort, microphone, sent }: Run): void {
    abort.abort();
    microphone?.discard();
    if (sent !== undefined) cancelSpeech(sent, this.fetch);
  }

  private end(end?: DictationEnd): void {
    this.run = undefined;
    this.show(end ? { phase: "off", end } : { phase: "off" });
  }

  private show(state: DictationState): void {
    this.current = state;
    for (const listener of [...this.listeners]) listener(state);
  }
}
