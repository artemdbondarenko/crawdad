import { version } from "../package.json";

export const VERSION: string = version;

/** Shown until the app can open the page of the service. */
export function notReadyText(appVersion: string): string {
  return `Crawdad Desktop ${appVersion}: this build cannot open Crawdad yet. Open Crawdad in a browser.`;
}
