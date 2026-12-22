// Starts the service with the agent `fake` and the test build of the app, as the owner would
// (S-APP-1). Needs `./mvnw package` before it; run it with `pnpm smoke`.
import assert from "node:assert/strict";
import type { ChildProcess } from "node:child_process";
import { after, before, test } from "node:test";
import { cleanUp, closeApp, openApp } from "./app.ts";
import { pair, startService } from "./service.ts";

let service: ChildProcess;
let address: string;

before(async () => {
  ({ service, address } = await startService());
});

after(() => {
  service.kill();
  cleanUp();
});

test("S-APP-1, APP-1, APP-18: pairs in the window and is still paired after a restart", async () => {
  const first = await openApp(address);
  await first.page.getByLabel("Pairing code").waitFor();
  assert.equal(first.page.url(), address);
  await pair(first.page);
  await closeApp(first.app);

  const second = await openApp(address);
  await second.page.getByRole("button", { name: "New chat" }).waitFor();
  assert.equal(await second.page.getByLabel("Pairing code").isVisible(), false);
  await closeApp(second.app);
});
