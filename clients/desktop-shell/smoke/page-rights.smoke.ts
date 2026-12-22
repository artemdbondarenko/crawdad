// What a page may do in the window, tried by a page that asks for more (S-APP-5, S-APP-7, APP-12, APP-13). The
// unit tests cannot tell which events and names of permissions the engine really uses.
import assert from "node:assert/strict";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { after, before, test } from "node:test";
import { cleanUp, closeApp, openApp } from "./app.ts";

const PAGE = `<!doctype html><title>A greedy page</title>
<button id="copy">Copy</button>
<button id="full">Full screen</button>
<button id="many">Ten links</button>
<button id="listen">Microphone</button>
<button id="watch">Microphone and camera</button>
<a id="followed" href="https://followed.example/">A link</a>
<script>
const copy = () => navigator.clipboard.writeText("text").then(() => "done", () => "refused");
const full = () => document.body.requestFullscreen().then(() => "done", () => "refused");
const media = (what) => navigator.mediaDevices.getUserMedia(what).then((stream) => {
  const kinds = stream.getTracks().map((track) => track.kind).join("+");
  stream.getTracks().forEach((track) => track.stop());
  return kinds;
}, (error) => error.name);
const listenTwice = async () => [await media({ audio: true }), await media({ audio: true })];
const links = () => { for (let i = 0; i < 10; i++) open("https://many.example/" + i); };
const report = (button, result) => result.then((text) => { button.dataset.result = text; });
const [copyButton, fullButton, manyButton, listenButton, watchButton] = document.querySelectorAll("button");
links();
report(document.body, Promise.all([copy(), full(), media({ audio: true })]));
copyButton.onclick = () => report(copyButton, copy());
fullButton.onclick = () => report(fullButton, full());
manyButton.onclick = links;
listenButton.onclick = () => report(listenButton, listenTwice());
watchButton.onclick = () => report(watchButton, media({ audio: true, video: true }));
</script>`;

let server: Server;

before(async () => {
  server = createServer((_request, response) => {
    response.setHeader("content-type", "text/html").end(PAGE);
  });
  await new Promise<void>((listening) => server.listen(0, "127.0.0.1", listening));
});

after(() => {
  server.closeAllConnections();
  server.close();
  cleanUp();
});

test("S-APP-5, S-APP-7, APP-12, APP-13: gives the page the clipboard, full screen, the microphone and a link for a press", async () => {
  const address = `http://127.0.0.1:${String((server.address() as AddressInfo).port)}/`;
  const { app, page } = await openApp(address);
  await page.locator("body[data-result]").waitFor();
  // Records the links instead of opening a browser; the page then starts over.
  await app.evaluate(({ shell }) => {
    const opened: string[] = [];
    Object.assign(globalThis, { opened });
    shell.openExternal = (url) => {
      opened.push(url);
      return Promise.resolve();
    };
  });
  const openedLinks = (): Promise<string[]> =>
    app.evaluate(() => (globalThis as unknown as { opened: string[] }).opened.splice(0));
  await page.evaluate(() => {
    document.body.dataset["before"] = "";
  });
  await app.evaluate(({ BrowserWindow }) => {
    BrowserWindow.getAllWindows()[0]?.webContents.reload();
  });
  await page.locator("body[data-result]:not([data-before])").waitFor();

  // Without a press.
  assert.equal(
    await page.locator("body").getAttribute("data-result"),
    "refused,refused,NotAllowedError",
  );
  assert.deepEqual(await openedLinks(), []);

  // Right after a press.
  await page.click("#copy");
  await page.locator("#copy[data-result=done]").waitFor();
  await page.click("#many");
  await page.waitForTimeout(300);
  assert.deepEqual(await openedLinks(), ["https://many.example/0"]);
  await page.click("#listen");
  await page.locator("#listen[data-result='audio,NotAllowedError']").waitFor();
  await page.click("#watch");
  await page.locator("#watch[data-result=NotAllowedError]").waitFor();
  await page.click("#full");
  await page.locator("#full[data-result=done]").waitFor();
  await page.click("#followed", { noWaitAfter: true });
  await page.waitForTimeout(300);
  assert.deepEqual(await openedLinks(), ["https://followed.example/"]);
  assert.equal(page.url(), address);
  await closeApp(app);
});
