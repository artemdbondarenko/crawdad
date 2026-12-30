import { colourFile, type ColourRequest } from "./file-highlighter";

/**
 * Colours the code of a file beside the page (`VIEW-4`). The page ends this worker when it takes too long, so nothing
 * here looks at the clock.
 */
const scope = self as unknown as {
  onmessage: ((event: MessageEvent<ColourRequest>) => void) | null;
  postMessage(answer: unknown): void;
};
scope.onmessage = ({ data }) => scope.postMessage(colourFile(data));
