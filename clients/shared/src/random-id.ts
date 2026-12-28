/** An id the client makes for something it sends: 32 random characters of `0-9a-f` (`SPEECH-3`, `PIC-9`). */
export function randomId(): string {
  // Not `randomUUID`, which a browser gives only to pages it holds for secure.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}
