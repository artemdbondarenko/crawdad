/** How often the loudness is told, times a second of sound (`VOICE-15`). */
export const LEVELS_A_SECOND = 15;

/** Decibels of full scale that are drawn as silence, about a quiet room, and as the loudest speech; browsers bring usual speech to about -20. */
const QUIET = -55;
const LOUD = -8;

/** Measures how loud the sound is, a few times a second, as a number from 0 (quiet) to 1 (loud speech). */
export class Loudness {
  private readonly samples: number;
  private readonly tell: (level: number) => void;
  private squares = 0;
  private count = 0;

  /** @param rate samples a second of the sound */
  constructor(rate: number, tell: (level: number) => void) {
    this.samples = rate / LEVELS_A_SECOND;
    this.tell = tell;
  }

  add(piece: Float32Array): void {
    for (const sample of piece) this.squares += sample * sample;
    this.count += piece.length;
    if (this.count < this.samples) return;
    const decibels = 10 * Math.log10(this.squares / this.count);
    this.squares = 0;
    this.count = 0;
    // As the ear does, by the logarithm: a quiet voice is seen too. Complete silence is minus infinity.
    this.tell(Math.min(1, Math.max(0, (decibels - QUIET) / (LOUD - QUIET))));
  }
}
