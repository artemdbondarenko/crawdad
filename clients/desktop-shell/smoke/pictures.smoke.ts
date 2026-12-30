// Pastes pictures in the window and sends them to the agent `fake` (S-PIC-1, S-PIC-5), which
// makes one too (S-PIC-8). The unit tests have neither a clipboard nor a canvas, and the policy
// of the page decides what of a picture is shown.
import assert from "node:assert/strict";
import type { ChildProcess } from "node:child_process";
import { after, before, test } from "node:test";
import type { ElectronApplication, Page } from "playwright-core";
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

/** Puts a picture of one colour into the clipboard of the app and pastes it as the owner would. */
async function paste(app: ElectronApplication, page: Page, width: number, height: number) {
  await app.evaluate(
    async ({ clipboard, ClipboardItem, nativeImage }, size) => {
      const pixels = Buffer.alloc(size.width * size.height * 4, Buffer.from([210, 90, 10, 255]));
      const png = new Uint8Array(nativeImage.createFromBitmap(pixels, size).toPNG());
      const picture = new Blob([png], { type: "image/png" });
      await clipboard.write([new ClipboardItem({ "image/png": picture })]);
    },
    { width, height },
  );
  // It is closed until the service has answered what was pressed before.
  await page.locator("textarea:enabled").focus();
  await page.keyboard.press("Control+V");
}

/** Presses a button once it has stood still for the pause in which it does nothing (`UI-39`). */
async function press(page: Page, name: string) {
  const button = page.getByRole("button", { name, exact: true });
  await button.waitFor();
  await page.waitForTimeout(700);
  await button.click();
}

const loaded = (page: Page) =>
  page
    .locator('[data-role="picture"] img')
    .last()
    .evaluate(async (image: HTMLImageElement) => {
      await image.decode();
      return [image.naturalWidth, image.naturalHeight];
    });

test("PIC-1, PIC-5, PIC-6, PIC-7, PIC-28: sends pasted pictures, shows them and one of the agent", async () => {
  const { app, page } = await openApp(address);
  await pair(page);
  await press(page, "Trust");

  await paste(app, page, 40, 30);
  await page.locator('[data-role="draft-picture"] canvas').waitFor();
  await page.getByLabel("Message", { exact: true }).fill("look");
  await press(page, "Send");
  await page.getByText(/Pictures: image\/png \d+ bytes/).waitFor();
  assert.equal(await page.locator('[data-role="draft-picture"]').count(), 0);
  assert.deepEqual(await loaded(page), [40, 30]);

  await paste(app, page, 5000, 3000);
  await page.getByText("Reduced to 3840 × 2304").waitFor();
  await page.getByRole("button", { name: "Open picture 1", exact: true }).press("Enter");
  await page.locator("dialog[open] canvas").waitFor();
  await page.keyboard.press("Escape");
  await press(page, "Send");
  await page.locator('[data-kind="user"]').nth(1).waitFor();
  await page.getByText(/You said:\s+Pictures: image\/png \d+ bytes/).waitFor();
  assert.deepEqual(await loaded(page), [3840, 2304]);

  await page.locator("textarea:enabled").fill("draw: ![A disc](/fake/picture.png)");
  await press(page, "Send");
  const answer = page.locator('[data-kind="agent"]').last();
  // The text names the same picture: only its description is there.
  await answer.getByText("A disc").waitFor();
  assert.equal(await answer.locator("img").count(), 1);
  assert.doesNotMatch(await answer.innerText(), /fake/);
  const made = await answer.locator("img").evaluate(async (image: HTMLImageElement) => {
    await image.decode();
    return [image.naturalWidth, image.naturalHeight];
  });
  assert.deepEqual(made, [48, 36]);
  await closeApp(app);
});
