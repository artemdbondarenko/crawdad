import type { PortOwner } from "./port-owner.ts";

/** Why the page is not open, and whether the app tries again by itself. */
export interface Failure {
  reason: "leads_away" | "certificate" | "other_user" | "unknown_user" | "unreachable";
  /** The name Chromium has for the error, where it helps. */
  error?: string;
  retry: boolean;
}

/** The first answer is a redirect to another address, which the window does not follow (APP-10). */
export const LEADS_AWAY: Failure = { reason: "leads_away", retry: true };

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
    return { reason: "certificate", error: name, retry: false };
  }
  if (owner === "other") {
    return { reason: "other_user", retry: true };
  }
  if (owner === "unknown") {
    return { reason: "unknown_user", retry: true };
  }
  return { reason: "unreachable", ...(code !== CANCELLED && { error: name }), retry: true };
}
