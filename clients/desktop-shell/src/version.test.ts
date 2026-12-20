import { readFileSync } from "node:fs";
import { expect, it } from "vitest";
import { VERSION, notReadyText } from "./version.ts";

it("takes the version of the app from its package.json", () => {
  const file = readFileSync(new URL("../package.json", import.meta.url), "utf8");

  expect(VERSION).toBe((JSON.parse(file) as { version: string }).version);
});

it("says that the app cannot open Crawdad yet, with the version", () => {
  expect(notReadyText("1.2.3")).toBe(
    "Crawdad Desktop 1.2.3: this build cannot open Crawdad yet. Open Crawdad in a browser.",
  );
});
