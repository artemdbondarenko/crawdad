// The window opens in the size the owner left it (S-APP-1, APP-2). No service is needed: the
// window opens also when the page does not.
import assert from "node:assert/strict";
import { after, test } from "node:test";
import { cleanUp, closeApp, openApp } from "./app.ts";

const NOBODY = "http://127.0.0.1:1/";

after(cleanUp);

test("S-APP-1, APP-2: opens in the size the window had when it was closed", async () => {
  const first = await openApp(NOBODY);
  await first.app.evaluate(({ BrowserWindow }) => {
    BrowserWindow.getAllWindows()[0]?.setSize(700, 500);
  });
  await closeApp(first.app);

  const second = await openApp(NOBODY);
  const size = await second.app.evaluate(({ BrowserWindow }) =>
    BrowserWindow.getAllWindows()[0]?.getSize(),
  );
  await closeApp(second.app);

  assert.deepEqual(size, [700, 500]);
});
