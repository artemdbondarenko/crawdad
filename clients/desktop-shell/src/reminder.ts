import type { Texts } from "@crawdad/shared/texts";

const DAY = 24 * 60 * 60 * 1000;
/** About as often as Electron releases a major version (ADR-0015, decision 5). */
const REMIND_AFTER_DAYS = 8 * 7;

/**
 * Whether to remind the owner to update Electron and build the app again (APP-21): from 8 weeks after
 * the day of the build, at most once a day. A clock that went back reminds of nothing.
 *
 * @param buildDay the day of the build, `YYYY-MM-DD` in UTC
 * @param lastShown when the reminder was last shown, in milliseconds since 1970
 */
export function isTimeToRemind(buildDay: string, now: number, lastShown?: number): boolean {
  const built = Date.parse(`${buildDay}T00:00:00Z`);
  if (Number.isNaN(built) || now - built < REMIND_AFTER_DAYS * DAY) {
    return false;
  }
  return lastShown === undefined || now - lastShown >= DAY;
}

export function reminderText(texts: Texts, buildDay: string, electronVersion: string): string {
  return texts.say("app.build_again.detail", {
    date: texts.day(buildDay),
    version: electronVersion,
  });
}
