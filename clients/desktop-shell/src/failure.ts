import type { PortOwner } from "./port-owner.ts";

/** Why the page is not open, and whether the app tries again by itself. */
export interface Failure {
  reason: string;
  retry: boolean;
}

/** The first answer is a redirect to another address, which the window does not follow (APP-10). */
export const LEADS_AWAY: Failure = {
  reason: "What answers there leads to another address, so it is not the service of Crawdad.",
  retry: true,
};

/** `ERR_BLOCKED_BY_CLIENT`: the app itself cancelled the request. */
const CANCELLED = -20;

/**
 * Explains an error of the engine to the owner.
 *
 * @param code the error code of Chromium, below zero
 * @param name the name Chromium has for it, such as `ERR_CONNECTION_REFUSED`
 * @param owner whose program serves the port, where the app checks it
 */
export function explainFailure(code: number, name: string, owner?: PortOwner): Failure {
  // Chromium keeps -200 to -299 for what is wrong with a certificate.
  if (code <= -200 && code > -300) {
    return {
      reason: `The certificate of the service is not accepted (${name}). Nothing was sent to it.`,
      retry: false,
    };
  }
  if (owner === "other") {
    return {
      reason: "The port is used by a program of another user. Nothing was sent to it.",
      retry: true,
    };
  }
  if (owner === "unknown") {
    return {
      reason: "The system does not tell whose program uses the port. Nothing was sent to it.",
      retry: true,
    };
  }
  return {
    reason: `The service cannot be reached${code === CANCELLED ? "" : ` (${name})`}.`,
    retry: true,
  };
}
