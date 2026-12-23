import { textsOf } from "@crawdad/shared/texts";
import { describe, expect, it } from "vitest";
import { isTimeToRemind, reminderText } from "./reminder.ts";

const DAY = 24 * 60 * 60 * 1000;
const BUILT = Date.parse("2026-12-20T00:00:00Z");

describe("isTimeToRemind", () => {
  it("APP-21: reminds from 8 weeks after the day of the build", () => {
    expect(isTimeToRemind("2026-12-20", BUILT + 56 * DAY - 1)).toBe(false);
    expect(isTimeToRemind("2026-12-20", BUILT + 56 * DAY)).toBe(true);
    expect(isTimeToRemind("2026-12-20", BUILT + 400 * DAY)).toBe(true);
  });

  it("APP-21: reminds at most once a day", () => {
    const now = BUILT + 60 * DAY;

    expect(isTimeToRemind("2026-12-20", now, now - DAY + 1)).toBe(false);
    expect(isTimeToRemind("2026-12-20", now, now - DAY)).toBe(true);
  });

  it("APP-21: reminds of nothing when the clock went back", () => {
    const now = BUILT + 60 * DAY;

    expect(isTimeToRemind("2026-12-20", now, now + 5 * DAY)).toBe(false);
    expect(isTimeToRemind("2026-12-20", BUILT - DAY)).toBe(false);
  });

  it("APP-21: reminds of nothing without a day of the build", () => {
    expect(isTimeToRemind("", BUILT + 100 * DAY)).toBe(false);
  });
});

describe("reminderText", () => {
  it("APP-21: names the day of the build and the version of Electron", () => {
    expect(reminderText(textsOf("en", "en-GB"), "2026-12-20", "45.8.2")).toBe(
      "This build of Crawdad is from 20 December 2026. Its browser engine, Electron 45.8.2, does not get " +
        "security fixes by itself. Update Electron in the repository and build the app again; on " +
        "Ubuntu, install it again too.",
    );
  });

  it("APP-21, LANG-6: says the day of the build in Russian", () => {
    expect(reminderText(textsOf("ru", "ru-RU"), "2026-12-20", "45.8.2")).toContain(
      "20 декабря 2026 г. была сделана эта сборка Crawdad. Её браузерный движок, Electron 45.8.2,",
    );
  });
});
