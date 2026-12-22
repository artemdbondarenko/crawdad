// Dictates a message in the app with the microphone Chromium plays itself (S-VOICE-1, S-VOICE-4). The recognizer
// is not installed here, so the test answers the requests with sound in place of the service.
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

test("S-VOICE-1, S-VOICE-4, VOICE-5, VOICE-14, VOICE-15: dictates a text into the field and sends it", async () => {
  const { app, page } = await openApp(address);
  await pair(page);
  const line = page.locator("[data-role=voice-status]");
  const field = page.getByRole("textbox", { name: "Message" });
  // A button that has just appeared or changed does nothing for a moment (UI-39).
  const press = async (selector: string): Promise<void> => {
    await page.locator(`${selector}:enabled`).waitFor();
    await page.waitForTimeout(700);
    await page.click(selector);
  };
  await press("[data-role=trust-give]");

  // The service itself says that nothing is installed.
  await press("[data-role=voice]");
  await line.getByText("crawdad speech install").waitFor();
  assert.equal(await page.getAttribute("[data-role=voice]", "data-voice-state"), "off");

  let sound: Buffer = Buffer.alloc(0);
  await page.route("**/speech", (route) => route.fulfill({ status: 204 }));
  await page.route("**/speech/*", async (route) => {
    sound = route.request().postDataBuffer() ?? sound;
    await route.fulfill({ json: { text: "Run the tests." } });
  });
  const silentTitle = await page.title();
  // Notes what the button and the signal do, in their order.
  await page.evaluate(() => {
    const seen: string[] = [];
    Object.assign(window, { seen });
    const button = document.querySelector<HTMLElement>("[data-role=voice]");
    if (!button) throw new Error("No microphone button");
    new MutationObserver(() => seen.push(button.dataset["voiceState"] ?? "")).observe(button, {
      attributeFilter: ["data-voice-state"],
    });
    const start = OscillatorNode.prototype.start;
    OscillatorNode.prototype.start = function (when) {
      seen.push("signal");
      start.call(this, when);
    };
  });
  await press("[data-role=voice]");
  await page.locator("[data-role=voice][data-voice-state=recording]").waitFor();
  assert.match(await page.title(), /^\u{1f3a4} Microphone on/u);
  const seen = await page.evaluate(() => (window as unknown as { seen: string[] }).seen);
  assert.deepEqual(seen, ["starting", "waiting", "signal", "recording"]);
  await line.getByText("0:01").waitFor();
  // The test microphone beeps once a second, so the graph has high bars and low ones.
  const heights = await page
    .locator("[data-role=voice-level] rect")
    .evaluateAll((bars) => bars.map((bar) => Number(bar.getAttribute("height"))));
  assert.ok(Math.max(...heights) > 10 && Math.min(...heights) < 3, heights.join(" "));
  await press("[data-role=voice]");

  await line.getByText("Check the text before you send it.").waitFor();
  assert.equal(await page.title(), silentTitle);
  assert.equal(await field.inputValue(), "Run the tests.");
  // At least the second that was shown, and not silence: 16000 samples of 2 bytes.
  assert.ok(sound.length >= 32_000 && sound.length % 2 === 0, String(sound.length));
  const samples = new Int16Array(new Uint8Array(sound).buffer);
  assert.ok(samples.some((sample) => Math.abs(sample) > 1000));

  await press("[data-role=chat] [type=submit]");
  await page.getByText("You said: Run the tests.").waitFor();
  await closeApp(app);
});
