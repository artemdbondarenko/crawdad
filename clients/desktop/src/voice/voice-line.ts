import type { ButtonGuard } from "../widgets/guard";
import {
  isMicrophoneOn,
  WARNING_SECONDS,
  type DictationEnd,
  type DictationState,
} from "./dictation";
import { LevelGraph } from "./level-graph";
import { duration, wordsFor } from "./words";

type Kind = "waiting" | "recording" | "warning" | "recognizing" | "check" | "error";

/**
 * The line at the message field about a dictation (`VOICE-7`, `VOICE-13`), with the graph of how loud the microphone
 * hears (`VOICE-15`) and **Cancel** (`VOICE-4`).
 */
export class VoiceLine {
  readonly element: HTMLElement;
  private readonly words: HTMLElement;
  private readonly time: HTMLElement;
  private readonly graph: LevelGraph;
  private readonly cancel: HTMLButtonElement;

  constructor(doc: Document, guard: ButtonGuard, cancel: () => void) {
    this.element = doc.createElement("div");
    this.element.dataset["role"] = "voice-status";
    this.element.hidden = true;
    this.words = doc.createElement("span");
    // A screen reader says when these words change. The time is not in them, or it would say every second.
    this.words.setAttribute("role", "status");
    this.time = doc.createElement("span");
    this.graph = new LevelGraph(doc);
    this.cancel = doc.createElement("button");
    this.cancel.type = "button";
    this.cancel.dataset["role"] = "voice-cancel";
    this.cancel.textContent = "Cancel";
    guard.hold(this.cancel, "voice-cancel");
    this.cancel.addEventListener("click", cancel);
    this.element.append(this.words, this.time, this.graph.element, this.cancel);
  }

  /** Draws how loud the microphone hears now. */
  hear(level: number): void {
    this.graph.add(level);
  }

  /** Shows the dictation or, once it is off, how the last one ended, as long as that matters. */
  show(state: DictationState, end: DictationEnd | undefined): void {
    const [kind, words] = lineFor(state, end);
    this.element.hidden = words === "";
    const on = isMicrophoneOn(state);
    // SVG has no property `hidden`. Nothing of what was heard stays.
    this.graph.element.toggleAttribute("hidden", !on);
    if (!on) this.graph.clear();
    this.cancel.hidden = state.phase === "off";
    this.time.textContent = state.phase === "recording" ? duration(state.seconds) : "";
    if (kind) this.element.dataset["voiceKind"] = kind;
    else delete this.element.dataset["voiceKind"];
    if (this.words.textContent !== words) this.words.textContent = words;
  }
}

function lineFor(
  state: DictationState,
  end: DictationEnd | undefined,
): [kind: Kind | undefined, words: string] {
  switch (state.phase) {
    case "starting":
      return [undefined, "Turning the microphone on…"];
    case "waiting":
      return ["waiting", "Microphone on. Wait for the signal…"];
    case "recording":
      if (state.ending) {
        return ["warning", `Microphone on, ends in less than ${WARNING_SECONDS} seconds`];
      }
      return state.silent
        ? ["warning", "Microphone on, but silent. Is it muted?"]
        : ["recording", "Microphone on"];
    case "recognizing":
      return ["recognizing", "Recognizing…"];
    case "off":
      if (!end) return [undefined, ""];
      return [end.kind === "text" ? "check" : "error", wordsFor(end)];
  }
}
