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

for (const [name, variables, language, said] of [
  ["Russian", { LANGUAGE: "ru:en", LANG: "ru_RU.UTF-8" }, "ru", "Не удалось открыть"],
  ["no language", { LANG: "C" }, "en", "Cannot open"],
] as const) {
  test(`S-LANG-4, LANG-4, LANG-5: speaks the language of a system in ${name}`, async () => {
    const { app } = await openApp(NOBODY, variables);
    // The page of the notice runs no scripts, so it is read from its address.
    const notice = await app.evaluate(async ({ BrowserWindow, WebContentsView }) => {
      for (let tries = 0; tries < 100; tries++) {
        const views = BrowserWindow.getAllWindows()[0]?.contentView.children ?? [];
        const urls = views.map((view) =>
          view instanceof WebContentsView ? view.webContents.getURL() : "",
        );
        const url = urls.find((one) => one.startsWith("data:"));
        if (url) return decodeURIComponent(url);
        await new Promise((resolve) => setTimeout(resolve, 100));
      }
      return "";
    });
    await closeApp(app);

    assert.match(notice, new RegExp(`<html lang="${language}">`));
    assert.match(notice, new RegExp(said));
  });
}
