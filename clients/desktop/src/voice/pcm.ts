/** The longest recording (`VOICE-8`), in seconds of recorded sound. */
export const MAX_SECONDS = 5 * 60;

/** Samples a second the service takes (`SPEECH-3`). */
const RATE = 16_000;
const MAX_SAMPLES = MAX_SECONDS * RATE;

/**
 * Makes of recorded pieces the sound the service takes (`SPEECH-3`): 16000 samples a second, 16-bit signed
 * little-endian, at most 5 minutes; what is longer is cut off at the end.
 *
 * @param rate samples a second of the pieces
 */
export async function toPcm(pieces: readonly Float32Array[], rate: number): Promise<ArrayBuffer> {
  const length = pieces.reduce((sum, piece) => sum + piece.length, 0);
  if (length === 0) return new ArrayBuffer(0);
  // Rounded up, a recording of exactly 5 minutes could be one sample too long for the service.
  const samples = Math.min(Math.ceil((length * RATE) / rate), MAX_SAMPLES);
  const context = new OfflineAudioContext(1, samples, RATE);
  const recorded = context.createBuffer(1, length, rate);
  const channel = recorded.getChannelData(0);
  let at = 0;
  for (const piece of pieces) {
    channel.set(piece, at);
    at += piece.length;
  }
  const source = context.createBufferSource();
  source.buffer = recorded;
  source.connect(context.destination);
  source.start();
  return encode((await context.startRendering()).getChannelData(0));
}

/** Writes samples of -1 to 1 as 16-bit signed little-endian numbers; louder ones are cut off. */
export function encode(samples: Float32Array): ArrayBuffer {
  const pcm = new DataView(new ArrayBuffer(samples.length * 2));
  samples.forEach((sample, i) => {
    pcm.setInt16(i * 2, Math.max(-1, Math.min(1, sample)) * 32_767, true);
  });
  return pcm.buffer;
}
